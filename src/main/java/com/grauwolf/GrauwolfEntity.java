package com.grauwolf;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.animation.AnimationController;
import software.bernie.geckolib.animation.AnimationState;
import software.bernie.geckolib.animation.PlayState;
import software.bernie.geckolib.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;

/** AI を持たない Mob。搭乗者がそのまま操縦する。 */
public class GrauwolfEntity extends Mob implements GeoEntity {
    // バニラは降車を取り消すと Shift 状態を消すので、しゃがみは機体が自分で持って全員に同期する
    private static final EntityDataAccessor<Boolean> SNEAKING =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.BOOLEAN);
    // 無人ならしゃがんでハッチを開け、最後の姿勢で止まる（召喚直後と降車後で共通。別の待機曲へ繋ぐと切り替えで動く）
    private static final RawAnimation EMPTY = RawAnimation.begin().thenPlayAndHold("crouch");

    private static final RawAnimation STAND_UP = RawAnimation.begin().thenPlayAndHold("stand_up");
    private static final RawAnimation WALK = RawAnimation.begin().thenLoop("walk");
    private static final RawAnimation DASH = RawAnimation.begin().thenLoop("dash");
    private static final RawAnimation JUMP = RawAnimation.begin().thenPlayAndHold("jump");
    private static final RawAnimation LAND = RawAnimation.begin().thenPlayAndHold("land");
    private static final RawAnimation SNEAK = RawAnimation.begin().thenPlayAndHold("sneak");
    private static final RawAnimation SNEAK_WALK = RawAnimation.begin().thenLoop("sneak_walk");

    private static final int STAND_TICKS = 60;   // stand_up の長さ
    private static final int WINDUP_TICKS = 8;   // jump が沈み切って伸び始めるまで
    private static final int LAND_TICKS = 22;   // land の長さ + 補間

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);

    // 操縦しているクライアントが毎 tick 書き込む
    public boolean dashInput;
    public boolean jumpInput;

    private int rideTicks;
    private int jumpTicks;
    private int airTicks;
    private int landTicks;
    private float throttle;
    private int gait; // 直前の移動アニメ 0:静止 1:歩き 2:ダッシュ
    /** 描画中の胴体の揺れ。操縦者のクライアントだけが持つ。 */
    public Vec3 seatOffset;
    boolean dismounting; // 降車キーでの降車中（Shift を押していても通す）

    public GrauwolfEntity(EntityType<? extends Mob> type, Level level) {
        super(type, level);
        setPersistenceRequired();
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 500)
                .add(Attributes.ARMOR, 20)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1)
                .add(Attributes.STEP_HEIGHT, 1.5);
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (isVehicle() || player.isSecondaryUseActive()) return InteractionResult.PASS;
        if (!level().isClientSide) player.startRiding(this);
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    public LivingEntity getControllingPassenger() {
        return getFirstPassenger() instanceof Player player ? player : null;
    }

    @Override
    public void tick() {
        super.tick();
        if (isVehicle()) {
            rideTicks++;
        } else {
            rideTicks = 0;
            jumpTicks = 0;
            throttle = 0;
            dashInput = jumpInput = false;
            if (!level().isClientSide) setSneaking(false);
            seatOffset = null;
            gait = 0;
        }
        if (landTicks > 0) landTicks--;
        if (onGround()) {
            if (airTicks > 6) {
                landTicks = LAND_TICKS;
                jumpTicks = 0;
            }
            airTicks = 0;
        } else {
            airTicks++;
        }
    }

    void dismountPilot(Player pilot) {
        dismounting = true;
        pilot.stopRiding();
        dismounting = false;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(SNEAKING, false);
    }

    public void setSneaking(boolean value) {
        entityData.set(SNEAKING, value);
    }

    private boolean sneaking() {
        return isVehicle() && entityData.get(SNEAKING);
    }

    private boolean busy() {
        return rideTicks < STAND_TICKS || landTicks > 0 || (jumpTicks > 0 && jumpTicks < WINDUP_TICKS);
    }

    @Override
    protected void tickRidden(Player player, Vec3 input) {
        super.tickRidden(player, input);
        // 重い機体: 移動中か、視線が大きく外れた時だけ、ゆっくり向きを合わせる（コックピットで見回せる）
        float diff = Mth.wrapDegrees(player.getYRot() - getYRot());
        if (rideTicks >= STAND_TICKS && (throttle != 0 || player.zza != 0 || Math.abs(diff) > 50)) {
            setYRot(Mth.approachDegrees(getYRot(), player.getYRot(), 3));
        }
        yRotO = getYRot();
        yBodyRot = yHeadRot = getYRot();

        if (jumpTicks == 0 && jumpInput && onGround() && !busy() && !sneaking()) {
            jumpTicks = 1;
        } else if (jumpTicks > 0) {
            jumpTicks++;
            if (jumpTicks == WINDUP_TICKS) {
                setDeltaMovement(getDeltaMovement().x, 0.75, getDeltaMovement().z);
                hasImpulse = true;
            } else if (jumpTicks > WINDUP_TICKS + 6 && onGround()) {
                jumpTicks = 0;
            }
        }
    }

    @Override
    protected Vec3 getRiddenInput(Player player, Vec3 input) {
        float target = busy() ? 0 : player.zza > 0 ? 1 : player.zza < 0 ? -0.5F : 0;
        throttle = Mth.approach(throttle, target, 0.08F);
        return new Vec3(busy() ? 0 : player.xxa * 0.3F, 0, throttle);
    }

    @Override
    protected float getRiddenSpeed(Player player) {
        if (sneaking()) return 0.045F;
        return dashInput && throttle > 0 ? 0.21F : 0.09F;
    }

    @Override
    public boolean causeFallDamage(float distance, float multiplier, DamageSource source) {
        return false;
    }

    // コックピットの目の位置（地上 6.9、後ろ 0.55）から逆算。立ち上がり中は腰の高さに追従する
    @Override
    protected Vec3 getPassengerAttachmentPoint(Entity passenger, EntityDimensions dimensions, float partialTick) {
        // 操縦者の画面では実際の姿勢に合わせる
        if (seatOffset != null) {
            return new Vec3(0, 5.98, -0.55).add(seatOffset).yRot(-getYRot() * Mth.DEG_TO_RAD);
        }
        double crouched = 1 - Mth.smoothstep(Mth.clamp((rideTicks - 23) / 28.0, 0, 1));
        return new Vec3(0, 5.98 - 2.25 * crouched, -0.55 + 0.6 * crouched)
                .yRot(-getYRot() * Mth.DEG_TO_RAD);
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        Vec3 front = position().add(new Vec3(0, 0, 4).yRot(-getYRot() * Mth.DEG_TO_RAD));
        AABB box = passenger.getDimensions(passenger.getPose()).makeBoundingBox(front);
        return level().noCollision(passenger, box) ? front : super.getDismountLocationForPassenger(passenger);
    }

    @Override
    public boolean isPushable() {
        return false;
    }

    // 脚や背中は当たり判定より前後に張り出すので、描画の判定は広く取る
    @Override
    public AABB getBoundingBoxForCulling() {
        return super.getBoundingBoxForCulling().inflate(3, 1, 3);
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        // 再生速度は接地した足が滑らない値（移動速度 ÷ アニメの歩幅）。曲ごとに固定しないと位相が飛ぶ
        controllers.add(new AnimationController<>(this, "main", 8, this::animate).setAnimationSpeedHandler(mech -> {
            var controller = mech.getAnimatableInstanceCache().<GrauwolfEntity>getManagerForId(mech.getId())
                    .getAnimationControllers().get("main");
            var raw = controller.getCurrentRawAnimation();
            return raw == WALK ? 1.4 : raw == DASH ? 1.2 : 1.0;
        }));
    }

    private PlayState animate(AnimationState<GrauwolfEntity> state) {
        if (!isVehicle()) {
            state.getController().transitionLength(8);
            return state.setAndContinue(EMPTY);
        }
        // 補間の分だけ長く見ないと、立ち上がりの終わりが切れる
        if (rideTicks < STAND_TICKS + 8) return state.setAndContinue(STAND_UP);
        boolean jumping = jumpTicks > 0 || airTicks > 4;
        // 踏み切りと着地は短い動きなので、補間を短くする
        state.getController().transitionLength(jumping || landTicks > 0 ? 2 : 8);
        if (jumping) return state.setAndContinue(JUMP);
        if (landTicks > 0) return state.setAndContinue(LAND);

        boolean sneak = sneaking();
        // 操縦中は入力を離したら静止へ直行する（減速中に歩きが挟まり直さない）。閾値は行き来しないよう上下で変える
        double speed = Math.hypot(getX() - xo, getZ() - zo) * 20;
        boolean released = getControllingPassenger() instanceof Player pilot && pilot.isLocalPlayer()
                && pilot.zza == 0 && pilot.xxa == 0;
        if (released || speed < (gait != 0 ? 0.5 : sneak ? 0.6 : 1.2)) gait = 0;
        else gait = speed > (gait == 2 ? 4.5 : 6) ? 2 : 1;
        // shortcut: 後退も前進の歩きを流す。気になるなら逆再生の walk_back を追加
        if (sneak) return state.setAndContinue(gait == 0 ? SNEAK : SNEAK_WALK);
        if (gait == 2) return state.setAndContinue(DASH);
        if (gait == 1) return state.setAndContinue(WALK);
        return PlayState.STOP;
    }
    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }
}
