package com.grauwolf;

import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import org.joml.Quaternionf;

import java.util.function.BooleanSupplier;
import net.minecraft.world.phys.HitResult;

import net.minecraft.world.level.ClipContext;

import net.minecraft.world.entity.projectile.ProjectileUtil;

import net.minecraft.world.entity.projectile.Projectile;

import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import javax.annotation.Nullable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.DyeItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.fluids.FluidType;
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

    private static final RawAnimation DEPLOY_FALL = RawAnimation.begin().thenLoop("deploy_fall");
    private static final RawAnimation DEPLOY_LAND = RawAnimation.begin().thenPlayAndHold("deploy_land");
    private static final RawAnimation STAND_UP = RawAnimation.begin().thenPlayAndHold("stand_up");
    private static final RawAnimation WALK = RawAnimation.begin().thenLoop("walk");
    private static final RawAnimation DASH = RawAnimation.begin().thenLoop("dash");
    private static final RawAnimation STRAFE_RIGHT = RawAnimation.begin().thenLoop("strafe_right");
    private static final RawAnimation STRAFE_LEFT = RawAnimation.begin().thenLoop("strafe_left");
    private static final RawAnimation JUMP = RawAnimation.begin().thenPlayAndHold("jump");
    private static final RawAnimation DASH_JUMP = RawAnimation.begin().thenPlayAndHold("dash_jump");
    private static final RawAnimation LAND = RawAnimation.begin().thenPlayAndHold("land");
    private static final RawAnimation SNEAK = RawAnimation.begin().thenPlayAndHold("sneak");
    private static final RawAnimation DESTROYED = RawAnimation.begin().thenPlayAndHold("destroyed");
    private static final RawAnimation SNEAK_WALK = RawAnimation.begin().thenLoop("sneak_walk");
    private static final RawAnimation SWIM = RawAnimation.begin().thenLoop("swim");
    private static final RawAnimation SWIM_IDLE = RawAnimation.begin().thenLoop("swim_idle");

    // ストレートの時刻（tick、補間 2 tick 込み）: 腕が伸び切る、次を打てる、動き終わる
    private static final int PUNCH_HIT_TICK = 9, PUNCH_CHAIN_TICK = 13, PUNCH_END_TICK = 18;
    private static final float PUNCH_DAMAGE = 16;
    static final float WEAPON_MULTIPLIER = 4;
    private static final double PUNCH_REACH = 7, PUNCH_HALF_WIDTH = 2.5;
    private static final int BOARD_TICKS = 36;   // 手で持ち上げられて座るまで（board アニメの長さ）。この間はしゃがんだまま
    // しゃがみ姿勢で board アニメの手がある位置（機体基準、+Z が正面）
    private static final Vec3 HAND_REACH = new Vec3(-0.4, 3.2, 1.8);
    private static final Vec3 HAND_LIFT = new Vec3(-0.2, 4.6, 2.1);
    private static final int STAND_TICKS = 60;   // stand_up の長さ
    private static final int READY_TICKS = BOARD_TICKS + STAND_TICKS;
    private static final int DRAW_TICKS = 30;    // 立ち上がった後、肩の銃に手を伸ばして構えるまで
    // 降車: 先にしゃがみ、board の逆再生（unboard）で手がハッチから地面へ降ろす
    private static final int KNEEL_TICKS = 30;
    private static final int LEAVE_TICKS = KNEEL_TICKS + BOARD_TICKS;
    // 染めた色（DyeColor の名前）。空は元の塗装
    private static final EntityDataAccessor<String> PAINT =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<String> STICKERS =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Integer> FUEL =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> GUARDING =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> LEAVING =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.BOOLEAN);
    // 登場の段階（全員に同期）。着地後は乗り込み終わるまで LANDED のまま（途中で無人の曲に戻すと膝つきをやり直す）
    private static final EntityDataAccessor<Integer> DEPLOY =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.INT);
    // 上空の光の間は機体を描かない（透明化フラグはバニラの効果の更新で戻される）
    private static final EntityDataAccessor<Boolean> HIDDEN =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.BOOLEAN);
    // 棒で切り替える無人の立ち待機
    private static final EntityDataAccessor<Boolean> STANDING =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.BOOLEAN);
    private static final int NONE = 0, FALLING = 1, LANDED = 2;
    private static final int DEPLOY_HEIGHT = 40;
    private static final int DEPLOY_READY_TICKS = 100; // deploy_land の長さ
    private static final int WINDUP_TICKS = 8;   // jump が沈み切って伸び始めるまで
    private static final int LAND_TICKS = 22;   // land の長さ + 補間

    private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);

    // 操縦しているクライアントが毎 tick 書き込む
    public boolean dashInput;
    public boolean jumpInput;

    private int rideTicks;
    private int leaveTicks; // 降車を始めてからの tick（両側で数える）
    private int landedTicks; // 着地してからの tick（両側で数える）
    private Vec3 boardFrom = Vec3.ZERO; // 乗り込みを始めた時の位置（機体からの相対）
    private int jumpTicks;
    private boolean dashJump; // 走ったまま踏み切るジャンプ
    private int airTicks;
    private int landTicks;
    private float throttle;
    // 格闘の状態はサーバーのみ
    private int punchTicks; // 0 = 待機
    private boolean leftNext;
    private boolean punchQueued;
    private static final String[] MELEE_COMBO = {"slash", "slash_back", "stab"};
    private static final int COMBO_TICKS = 40;
    private static final float MELEE_SPEED = 0.67F; // 近接武器の曲は遅く流し、当たりと終わりの tick も同じだけ延ばす
    private int combo, lastSwing;
    public boolean freeLook; // 操縦者が見回している間は胴を回さない（両側で持つ）
    private int gait; // 直前の移動アニメ 0:静止 1:歩き 2:ダッシュ
    /** 描画中の胴体の揺れ。描画した各クライアントが持つ。 */
    public Vec3 seatOffset;
    private final GrauwolfPart[] parts;
    boolean dismounting; // 降車キーでの降車中（Shift を押していても通す）

    public GrauwolfEntity(EntityType<? extends Mob> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setDropChance(EquipmentSlot.MAINHAND, 2); // 持たせた銃は必ず返る
        setDropChance(EquipmentSlot.OFFHAND, 2);
        parts = new GrauwolfPart[Hitboxes.CUBES.size()];
        for (int i = 0; i < parts.length; i++) parts[i] = new GrauwolfPart(this, Hitboxes.CUBES.get(i));
        setId(ENTITY_COUNTER.getAndAdd(parts.length + 1) + 1); // 部位の id は本体の続き番号
    }

    @Override
    public void setId(int id) {
        super.setId(id);
        if (parts == null) return;
        for (int i = 0; i < parts.length; i++) parts[i].setId(id + i + 1);
    }

    @Override
    public boolean isMultipartEntity() {
        return true;
    }

    @Override
    public PartEntity<?>[] getParts() {
        return parts;
    }

    // 当たるのは部位だけ。本体の箱は地形との衝突に使う
    @Override
    public boolean isPickable() {
        return false;
    }

    private float crouchAmount() {
        if (entityData.get(DEPLOY) == FALLING) return 0;
        if (!isVehicle()) return entityData.get(STANDING) ? 0 : 1;
        if (sneaking()) return 1;
        if (leaving()) return (float) Mth.smoothstep(Mth.clamp(leaveTicks / (double) KNEEL_TICKS, 0, 1));
        return (float) (1 - ease(BOARD_TICKS + 23, BOARD_TICKS + 51));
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
        if (!isAlive() || isVehicle() || deploying()) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        ItemStack mine = getMainHandItem();
        ItemStack other = getOffhandItem();
        // 燃料セルで給油、修理キットで耐久を 1/4 回復。満タン・無傷なら使わず、乗り込みもしない
        boolean refuel = held.is(Grauwolf.part("fuel_cell"));
        if (refuel || held.is(Grauwolf.part("repair_kit"))) {
            if (refuel ? entityData.get(FUEL) >= FUEL_MAX : getHealth() >= getMaxHealth()) return InteractionResult.CONSUME;
            if (!level().isClientSide) {
                if (refuel) entityData.set(FUEL, Math.min(entityData.get(FUEL) + FUEL_PER_CELL, FUEL_MAX));
                else heal(getMaxHealth() / 4);
                playSound(refuel ? SoundEvents.BOTTLE_EMPTY : SoundEvents.ANVIL_USE, 1, 1);
                held.consume(1, player);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        // 染料で塗り替え、水入りバケツで元の塗装に戻す。マゼンタはテクスチャが無い
        DyeColor dye = held.getItem() instanceof DyeItem item ? item.getDyeColor() : null;
        if (dye != null && dye != DyeColor.MAGENTA || held.is(Items.WATER_BUCKET) && !paint().isEmpty()) {
            String color = dye == null ? "" : dye.getName();
            if (color.equals(paint())) return InteractionResult.PASS;
            if (!level().isClientSide) {
                entityData.set(PAINT, color);
                playSound(SoundEvents.DYE_USE, 1, 1);
                if (dye != null) held.consume(1, player);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (held.getItem() instanceof Stickers.StickerItem item) {
            var stickers = stickers();
            String slot = Stickers.SLOTS.stream().filter(s -> !stickers.containsKey(s)).findFirst().orElse(null);
            if (slot == null) return InteractionResult.CONSUME; // 満杯。乗り込まない
            if (!level().isClientSide) {
                stickers.put(slot, item.sticker);
                entityData.set(STICKERS, Stickers.format(stickers));
                playSound(SoundEvents.ITEM_FRAME_ADD_ITEM, 1, 1);
                held.consume(1, player);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        boolean give = isGun(held) || held.is(ItemTags.PICKAXES) || isMelee(held) || PackWeapons.shield(held) || PackWeapons.throwable(held);
        if (give || (player.isSecondaryUseActive() && hand == InteractionHand.MAIN_HAND && held.isEmpty() && !mine.isEmpty())) {
            // 銃を持って右クリックで持たせる（持ち替え）。素手で Shift 右クリックで返してもらう
            if (!level().isClientSide) {
                // 右手も渡すのも銃で左手が空なら二丁持ち（銃の種類は問わない）。それ以外は右手を持ち替える
                boolean dual = give && isGun(mine) && isGun(held) && other.isEmpty();
                setItemSlot(dual ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND, give ? held.copyWithCount(PackWeapons.throwable(held) ? held.getCount() : 1) : ItemStack.EMPTY);
                // split だとクリエイティブではバニラが個数を戻して手元にも残る。手のスロットごと差し替える
                if (give) player.setItemInHand(hand, ItemStack.EMPTY);
                if (!dual && !mine.isEmpty()) player.getInventory().placeItemBackInInventory(mine);
                // 返してもらう時と、銃でない物に持ち替える時は左手も返す
                if (!dual && !other.isEmpty() && !(give && isGun(held))) {
                    setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
                    player.getInventory().placeItemBackInInventory(other);
                }
                if (!dual && isGun(getMainHandItem())) MechGun.draw(this);
                else if (dual) left(() -> MechGun.draw(this));
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        // 素手 Shift 右クリック: 銃を返し終わった後は、最後に貼ったステッカーを剥がす
        if (player.isSecondaryUseActive() && hand == InteractionHand.MAIN_HAND && held.isEmpty() && !stickers().isEmpty()) {
            if (!level().isClientSide) {
                var stickers = stickers();
                String last = stickers.keySet().stream().reduce((a, b) -> b).orElseThrow();
                player.getInventory().placeItemBackInInventory(
                        new ItemStack(Grauwolf.STICKERS.get(stickers.remove(last)).get()));
                entityData.set(STICKERS, Stickers.format(stickers));
                playSound(SoundEvents.ITEM_FRAME_REMOVE_ITEM, 1, 1);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        // 棒で立ち待機と片膝を切り替える。立っている間は乗れないので、乗ろうとした時も先に膝をつかせる
        boolean stick = held.is(Items.STICK);
        if (stick || entityData.get(STANDING) && !player.isSecondaryUseActive()) {
            if (!level().isClientSide) {
                entityData.set(STANDING, !entityData.get(STANDING));
                entityData.set(DEPLOY, NONE); // 着地の曲が残っていると立ち姿勢に切り替わらない
                playSound(Grauwolf.SERVO.get(), 1.5F, 0.6F);
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if (player.isSecondaryUseActive()) return InteractionResult.PASS;
        if (!level().isClientSide) player.startRiding(this);
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    public LivingEntity getControllingPassenger() {
        return getFirstPassenger() instanceof Player player ? player : null;
    }

    // 下りの段差は落下にせず、足を着けたまま降りる。サーバーは操縦者の移動をまとめて受けるので、
    // 接地フラグではなく「足元に支えが無いか」で判断する（食い違うと位置を差し戻される）
    @Override
    public void move(MoverType type, Vec3 delta) {
        boolean walking = onGround() && delta.y <= 0 && !swimming();
        super.move(type, delta);
        if (!walking || !level().noCollision(this, getBoundingBox().move(0, -0.01, 0))) return;
        double drop = maxUpStep();
        if (!level().noCollision(this, getBoundingBox().expandTowards(0, -drop - 0.01, 0))) {
            super.move(MoverType.SELF, new Vec3(0, -drop, 0));
        }
    }

    /** 腰より深い水では泳ぐ。それより浅ければ陸と同じように歩く。 */
    public boolean swimming() {
        return getFluidHeight(FluidTags.WATER) > 3;
    }

    // バニラの水の抵抗・水流・溺れは受けない
    @Override
    public boolean isAffectedByFluids() {
        return false;
    }

    @Override
    public boolean isPushedByFluid(FluidType type) {
        return false;
    }

    @Override
    public boolean canDrownInFluidType(FluidType type) {
        return false;
    }

    // Space で浮上、Shift で潜る。水平の速さは陸と同じ（抵抗 0.9 に合わせた加速）
    @Override
    public void travel(Vec3 input) {
        if (swimming() && isControlledByLocalInstance() && getControllingPassenger() instanceof Player) {
            moveRelative(getSpeed() * 0.22F, input);
            // 水面（胸まで浸かる深さ 4.8）より上へは漕がず、押している間はそこに浮く
            double lift = jumpInput ? (getFluidHeight(FluidTags.WATER) > 4.8 ? 0.04 : 0) : sneaking() ? -0.04 : -0.006;
            setDeltaMovement(getDeltaMovement().add(0, lift, 0));
            move(MoverType.SELF, getDeltaMovement());
            setDeltaMovement(getDeltaMovement().scale(0.9));
        } else {
            super.travel(input);
        }
        // 岸に向かって Space を押すと這い上がる
        if (jumpInput && horizontalCollision && isInWater()) {
            setDeltaMovement(getDeltaMovement().x, 0.4, getDeltaMovement().z);
        }
    }

    @Override
    public void tick() {
        super.tick();
        // 操縦席の中には火も凍結も届かない
        if (!level().isClientSide && getControllingPassenger() instanceof Player pilot) {
            pilot.clearFire();
            pilot.setTicksFrozen(0);
            pilot.setAirSupply(pilot.getMaxAirSupply());
        }
        tickDeploy();
        if (level().isClientSide) {
            movementSounds();
            stepSounds();
            bodyEffects();
            rightRecoil.tick(getMainHandItem());
            leftRecoil.tick(getOffhandItem());
        }
        float crouch = crouchAmount();
        for (GrauwolfPart part : parts) part.follow(crouch);
        if (isVehicle()) {
            rideTicks++;
            leaveTicks = leaving() ? leaveTicks + 1 : 0;
            if (!level().isClientSide) {
                boardingSounds();
                // /item で持たせた銃やワールド再読込後の銃は未取り出しで、R も照準も効かないので座ったら取り出す
                if (rideTicks == READY_TICKS) {
                    if (isGun(getMainHandItem())) MechGun.draw(this);
                    if (isGun(getOffhandItem())) left(() -> MechGun.draw(this));
                }
                if (leaving()) tickLeave();
            }
        } else {
            rideTicks = 0;
            leaveTicks = 0;
            if (!level().isClientSide) entityData.set(LEAVING, false);
            jumpTicks = 0;
            throttle = 0;
            punchTicks = 0;
            if (!level().isClientSide) {
                triggerHeld = leftHeld = false;
                setAiming(false);
            }
            dashInput = jumpInput = false;
            if (!level().isClientSide) setSneaking(false);
            seatOffset = null;
            gait = 0;
        }
        if (!level().isClientSide && isGun(getOffhandItem())) {
            left(() -> MechGun.tick(this));
        }
        if (!level().isClientSide) {
            fire();
            burnFuel();
        }
        if (!level().isClientSide) {
            guardTicks = guarding() ? guardTicks + 1 : 0;
            // 閃光盾は 0.5 秒構え続けると光る（10 秒に 1 回）
            if (guardTicks == 10 && PackWeapons.flashShield(getMainHandItem()) && level().getGameTime() >= nextFlash
                    && getControllingPassenger() instanceof Player pilot) {
                nextFlash = level().getGameTime() + 200;
                PackWeapons.flash(this, pilot);
            }
        }
        if (!level().isClientSide && punchTicks > 0) {
            if (++punchTicks == swingTicks(PUNCH_HIT_TICK) && getControllingPassenger() instanceof Player pilot) {
                if (mining()) Digger.dig(this, pilot);
                else attackHit(pilot);
            }
            if (punchQueued && punchTicks >= swingTicks(PUNCH_CHAIN_TICK)) startPunch();
            else if (punchTicks > swingTicks(PUNCH_END_TICK)) punchTicks = 0;
        }
        if (landTicks > 0) landTicks--;
        if (swimming()) { // 泳ぎ中は踏み切りも着地も無い
            jumpTicks = airTicks = 0;
        } else if (onGround()) {
            if (airTicks > 6) {
                landTicks = LAND_TICKS;
                jumpTicks = 0;
            }
            airTicks = 0;
        } else {
            airTicks++;
        }
    }

    /** 描画側: 腕を振っている最中か。 */
    public boolean punching() {
        return cache.getManagerForId(getId()).getAnimationControllers().get("punch").getAnimationState()
                != AnimationController.State.STOPPED;
    }

    void punch() {
        if (rideTicks < READY_TICKS || leaving()) return;
        if (punchTicks == 0 || punchTicks >= swingTicks(PUNCH_CHAIN_TICK)) startPunch();
        else if (!mining()) punchQueued = true; // 打っている途中の連打は次の 1 発として予約
    }

    private int swingTicks(int ticks) {
        return isMelee(getMainHandItem()) ? Math.round(ticks / MELEE_SPEED) : ticks;
    }

    private static double swingSpeed(AnimationController<GrauwolfEntity> controller) {
        var playing = controller.getCurrentAnimation();
        String name = playing == null ? "" : playing.animation().name();
        return name.startsWith("slash") || name.startsWith("stab") ? MELEE_SPEED : 1;
    }

    public boolean mining() {
        return getMainHandItem().is(ItemTags.PICKAXES);
    }

    public static boolean isMelee(ItemStack stack) {
        return stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES) || stack.is(Items.MACE) || PackWeapons.melee(stack);
    }

    // 素手は右と左を交互に出す。近接武器は剣は 3 段、斧とメイスは左右の薙ぎ、ツルハシは右手だけ
    private void startPunch() {
        punchTicks = 1;
        punchQueued = false;
        String anim = leftNext && !mining() ? "punch_left" : "punch_right";
        if (isMelee(getMainHandItem())) {
            if (tickCount - lastSwing > COMBO_TICKS) combo = 0; // 間が空いたら 1 段目から
            lastSwing = tickCount;
            int step = combo++ % (getMainHandItem().is(ItemTags.SWORDS) || PackWeapons.melee(getMainHandItem()) ? 3 : 2);
            anim = MELEE_COMBO[step];
        }
        if (PackWeapons.throwable(getMainHandItem())) anim = "slash"; // 脚は踏み込み、腕は MeleeMotion が投げる形にする
        if (PackWeapons.flashShield(getMainHandItem())) anim = "punch_right"; // 盾は右手の突き出し。腕は MeleeMotion が動かす
        triggerAnim("punch", anim);
        playSound(Grauwolf.PUNCH_SWING.get(), 1.5F, 0.8F);
        leftNext = !leftNext;
    }
    private void attackHit(Player pilot) {
        ItemStack held = getMainHandItem();
        if (!PackWeapons.throwable(held)) {
            punchHit(pilot);
            return;
        }
        // 投げる瞬間だけ操縦者の視線を向く
        float yaw = getYRot(), pitch = getXRot(), head = getYHeadRot();
        setYRot(pilot.getYRot());
        setXRot(pilot.getXRot());
        setYHeadRot(pilot.getYRot());
        PackWeapons.throwOne(this, held);
        setYRot(yaw);
        setXRot(pitch);
        setYHeadRot(head);
    }

    // 照準の向き（機体の正面から 50° まで）の前方にいる生き物すべてを殴る
    private void punchHit(Player pilot) {
        float yaw = getYRot() + Mth.clamp(Mth.wrapDegrees(pilot.getYRot() - getYRot()), -50, 50);
        Vec3 forward = Vec3.directionFromRotation(0, yaw);
        // 近接武器は間合いが広く、武器の攻撃力の 2 倍を上乗せする
        boolean melee = isMelee(getMainHandItem());
        double reach = PUNCH_REACH + (melee ? 2 : 0);
        double width = PUNCH_HALF_WIDTH + (melee ? 1.5 : 0); // 薙ぎは横に広い
        double[] bonus = {0};
        if (melee) getMainHandItem().forEachModifier(EquipmentSlot.MAINHAND, (attribute, modifier) -> {
            if (attribute.is(Attributes.ATTACK_DAMAGE)) bonus[0] += 2 * modifier.amount();
        });
        // 武器を持って殴る時だけ 4 倍（操縦者の攻撃扱いなので Grauwolf の倍率は掛からない）
        float damage = (PUNCH_DAMAGE + (float) bonus[0]) * (getMainHandItem().isEmpty() ? 1 : WEAPON_MULTIPLIER);
        if (getMainHandItem().isEmpty()) Digger.smash(this, pilot, forward, reach, width);
        for (LivingEntity target : level().getEntitiesOfClass(LivingEntity.class,
                getBoundingBox().inflate(reach, 0, reach), e -> e != this && e != pilot && e.isAlive())) {
            Vec3 to = target.position().subtract(position());
            double ahead = to.x * forward.x + to.z * forward.z;
            double side = Math.abs(to.x * forward.z - to.z * forward.x);
            double half = target.getBbWidth() / 2;
            if (ahead < 0 || ahead - half > reach || side - half > width) continue;
            if (target.hurt(damageSources().playerAttack(pilot), damage)) {
                playSound(Grauwolf.PUNCH_HIT.get(), 2, 0.7F);
                target.knockback(1.2, -forward.x, -forward.z);
                if (level() instanceof ServerLevel server) {
                    double y = target.getY(0.6);
                    server.sendParticles(ParticleTypes.EXPLOSION, target.getX(), y, target.getZ(), 1, 0, 0, 0, 0);
                    server.sendParticles(ParticleTypes.CRIT, target.getX(), y, target.getZ(), 30, 0.4, 0.4, 0.4, 0.8);
                    server.broadcastEntityEvent(this, EVENT_PUNCH_HIT);
                }
            }
        }
    }

    @Override
    protected void addPassenger(Entity passenger) {
        freeLook = false;
        boardFrom = passenger.position().add(passenger.getVehicleAttachmentPoint(this)).subtract(position());
        super.addPassenger(passenger);
        if (!level().isClientSide && passenger instanceof Player) triggerAnim("punch", "board");
    }

    // 召喚（卵かコマンド）した時は上空から降ってくる。天井があれば空いている高さまで
    @Override
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, MobSpawnType type,
                                        @Nullable SpawnGroupData data) {
        deploy(level, DEPLOY_HEIGHT);
        return super.finalizeSpawn(level, difficulty, type, data);
    }

    /** 今の位置の上空へ移して降下を始める。天井があれば空いている高さまで。 */
    void deploy(CollisionGetter level, int maxHeight) {
        int height = 0;
        while (height < maxHeight && level.noCollision(this, getBoundingBox().move(0, height + 1, 0))) height++;
        if (height > 3) {
            landingY = getY();
            setPos(getX(), getY() + height, getZ());
            entityData.set(DEPLOY, FALLING);
        }
    }

    private double landingY; // 降下中の目印を出す高さ（保存しない）
    private static final int ORB_TICKS = 40;
    private int orbTicks;   // 呼び出し直後、機体を隠して上空の光として降りてくる残り tick

    public boolean hidden() {
        return entityData.get(HIDDEN);
    }

    /** 呼び出し: 最初は機体を見せず、上空の光点から始める。 */
    void deployFromOrbit() {
        orbTicks = ORB_TICKS;
        entityData.set(HIDDEN, true);
    }

    // 上空の橙色の光。大気を抜けると赤い輪になって弾け、中から機体が出る
    private void orb(ServerLevel server) {
        orbTicks--;
        setDeltaMovement(0, -0.3, 0);
        double size = 2 + 3.0 * (ORB_TICKS - orbTicks) / ORB_TICKS; // count 0 の速度の欄で大きさを送る
        far(server, Grauwolf.ORB.get(), getX(), getY() + 3, getZ(), 0, size, 1);
        if (orbTicks > 0) return;
        entityData.set(HIDDEN, false);
        far(server, Grauwolf.BURST.get(), getX(), getY() + 4, getZ(), 1, 0, 0);
        far(server, Grauwolf.BURST_SMOKE.get(), getX(), getY() + 4.1, getZ(), 1, 0, 0);
        playSound(SoundEvents.GENERIC_EXPLODE.value(), 8, 0.6F);
    }

    // 上空の演出は離れた所からも見えるように遠距離指定で送る
    private static void far(ServerLevel server, ParticleOptions particle, double x, double y, double z,
                            int count, double spread, double speed) {
        for (ServerPlayer player : server.players()) {
            server.sendParticles(player, particle, true, x, y, z, count, spread, spread, spread, speed);
        }
    }

    // 着地点の輪と光の柱。離れた所からも見えるように遠距離指定で送る
    private void marker(ServerLevel server) {
        far(server, Grauwolf.MARKER.get(), getX(), landingY + 0.1, getZ(), 1, 0, 0);
        for (double y = landingY + 1; y < getY(); y += 2) far(server, Grauwolf.BEAM.get(), getX(), y, getZ(), 1, 0, 0);
    }

    private boolean wasSneaking;

    private RawAnimation stepAnim;
    private double stepTimer;

    // 足音は歩きアニメの半周期ごと（再生速度込みの tick 数）。GeckoLib の音キーは周期の頭が遅れるので使わない
    // shortcut: 歩幅や再生速度を変えたらこの数字も直す
    private void stepSounds() {
        var manager = cache.getManagerForId(getId()).getAnimationControllers().get("main");
        RawAnimation anim = manager == null ? null : manager.getCurrentRawAnimation();
        double half = anim == WALK ? 30 / 1.4 / 2 : anim == DASH ? 20 / 1.2 / 2
                : anim == STRAFE_RIGHT || anim == STRAFE_LEFT ? 20 / 1.1 / 2 : anim == SNEAK_WALK ? 32 / 2.0 : 0;
        boolean moving = Math.hypot(getX() - xo, getZ() - zo) > 0.02;
        if (half == 0 || !moving || !onGround() || !isVehicle()) {
            stepAnim = null;
            return;
        }
        if (anim != stepAnim) {
            stepAnim = anim;
            stepTimer = 5; // アニメの切り替え補間が終わって足が着くまで
        }
        if (--stepTimer > 0) return;
        stepTimer += half;
        sound(Grauwolf.STEP.get(), sneaking() ? 0.8F : 2, 0.95F + random.nextFloat() * 0.1F);
        leftFoot = !leftFoot;
        if (sneaking()) return;
        Vec3 foot = local(leftFoot ? 1.3 : -1.3, 0.2, 0.3);
        dust(foot, 20, 0.6);
        for (int i = 0; i < 6; i++) level().addParticle(ParticleTypes.POOF, foot.x, foot.y, foot.z,
                random.nextGaussian() * 0.08, 0.02, random.nextGaussian() * 0.08);
        shake(anim == DASH ? 0.6F : 0.3F);
    }

    // 踏み切りと着地は他人の画面に操作が届かないので、各クライアントが機体の動きから判断する
    private void movementSounds() {
        boolean sneak = sneaking();
        if (sneak != wasSneaking && isVehicle()) sound(Grauwolf.SERVO.get(), 0.8F, sneak ? 0.9F : 1.2F);
        wasSneaking = sneak;
        if (!isVehicle()) return;
        if (!onGround() && airTicks == 2 && getY() - yo > 0.1) {
            sound(Grauwolf.JUMP.get(), 2, 1);
            for (int i = 0; i < 60; i++) { // 背中の噴射
                Vec3 at = local(i % 2 == 0 ? 0.8 : -0.8, 4.8, -1.5);
                level().addParticle(ParticleTypes.FLAME, at.x, at.y - random.nextDouble(), at.z, 0, -0.35, 0);
            }
        }
        if (onGround() && airTicks > 6) {
            sound(Grauwolf.JUMP_LAND.get(), 3, 0.95F + random.nextFloat() * 0.1F);
            for (int i = 0; i < 32; i++) {
                double angle = Math.PI * 2 * i / 32, x = Math.cos(angle), z = Math.sin(angle);
                level().addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, getX() + x * 2, getY() + 0.2, getZ() + z * 2,
                        x * 0.15, 0.01, z * 0.15);
                dust(position().add(x * 2.5, 0.1, z * 2.5), 3, 0.3);
            }
            shake(2);
        }
    }

    private boolean leftFoot;
    /** 画面の揺れ。各クライアントが自分の画面用に持つ。 */
    public float shakePower;
    public int shakeStart;

    private void shake(float power) {
        // 強い揺れの最中は足音などの弱い揺れで上書きしない
        if (power < shakePower * (1 - (tickCount - shakeStart) / 10F)) return;
        shakePower = power;
        shakeStart = tickCount;
    }

    /** 機体基準の位置（+Z が正面）をワールドへ。 */
    private Vec3 local(double x, double y, double z) {
        return position().add(new Vec3(x, y, z).yRot(-getYRot() * Mth.DEG_TO_RAD));
    }

    private void dust(Vec3 at, int count, double spread) {
        BlockState ground = getBlockStateOn();
        if (ground.isAir()) return;
        var option = new BlockParticleOption(ParticleTypes.BLOCK, ground);
        for (int i = 0; i < count; i++) {
            level().addParticle(option, at.x + random.nextGaussian() * spread, at.y, at.z + random.nextGaussian() * spread,
                    0, 0.2, 0);
        }
    }

    private void scatter(ParticleOptions particle, int count, double up) {
        for (int i = 0; i < count; i++) {
            level().addParticle(particle, getRandomX(0.6), getY() + up + random.nextDouble() * 3, getRandomZ(0.6),
                    random.nextGaussian() * 0.1, random.nextDouble() * 0.1, random.nextGaussian() * 0.1);
        }
    }

    // ダッシュの噴射、被弾の火花、損傷した機体の煙と火
    private void bodyEffects() {
        if (hurtTime > 0 && hurtTime == hurtDuration - 1) {
            scatter(ParticleTypes.ELECTRIC_SPARK, 60, 3);
            scatter(ParticleTypes.CRIT, 30, 3);
            shake(1.2F);
        }
        float health = getHealth() / getMaxHealth();
        if (health <= 0.3F) scatter(ParticleTypes.LARGE_SMOKE, 2, 4);
        if (health <= 0.1F) {
            scatter(ParticleTypes.FLAME, 3, 3);
            if (tickCount % 7 == 0) scatter(ParticleTypes.ELECTRIC_SPARK, 6, 4);
        }
        if (stepAnim == DASH) {
            for (double side : new double[] {-0.8, 0.8}) {
                Vec3 at = local(side, 4.8, -1.5), back = local(0, 0, -0.3).subtract(position());
                level().addParticle(ParticleTypes.FLAME, at.x, at.y, at.z, back.x, -0.05, back.z);
                level().addParticle(ParticleTypes.SMOKE, at.x, at.y, at.z, back.x, 0, back.z);
            }
        }
    }

    private static final byte EVENT_PUNCH_HIT = 100;

    @Override
    public void handleEntityEvent(byte id) {
        if (id == EVENT_PUNCH_HIT) shake(1.5F);
        else super.handleEntityEvent(id);
    }

    // ハッチから抜ける蒸気
    private void steam() {
        if (!(level() instanceof ServerLevel server)) return;
        Vec3 at = local(0, 5.5, 0.8);
        server.sendParticles(ParticleTypes.CLOUD, at.x, at.y, at.z, 80, 1.2, 0.5, 1, 0.12);
    }

    // 大破。バニラの死亡（赤くなって横倒し・20 tick で煙になって消える）は使わず、
    // 操縦者を放り出してその場に崩れ、燃える残骸になってから爆散する
    private static final int WRECK_TICKS = 100;

    @Nullable
    private Player ejected; // 射出中の操縦者（噴射の煙を引く相手）

    private static final float DAMAGE_THRESHOLD = 5;

    // 装甲: しきい値以下の攻撃は通さない（防具で減る前の値で判定）。
    // 奈落と /kill は通す（奈落は 1 回 4 なので、無視すると落ち続ける）
    @Override
    public boolean hurt(DamageSource source, float amount) {
        if (amount <= DAMAGE_THRESHOLD && !source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return false;
        // 盾を構えている間は、正面側から来る攻撃を防ぐ
        Vec3 from = source.getSourcePosition();
        if (guarding() && from != null && !source.is(DamageTypeTags.BYPASSES_SHIELD)
                && from.subtract(position()).multiply(1, 0, 1).dot(Vec3.directionFromRotation(0, getYRot())) > 0) {
            playSound(net.minecraft.sounds.SoundEvents.SHIELD_BLOCK, 1.5F, 0.7F);
            return false;
        }
        return super.hurt(source, amount);
    }

    @Override
    public boolean canFreeze() {
        return false;
    }

    @Override
    public void die(DamageSource source) {
        LivingEntity pilot = getControllingPassenger();
        super.die(source);
        if (level().isClientSide) return;
        ejectPassengers();
        if (pilot instanceof Player player) ejected = player;
    }

    // 緊急脱出: ハッチの上から後ろ上へ撃ち出し、落下傘の代わりにゆっくり落とす
    private void launch(Player pilot) {
        Vec3 at = local(0, 5.5, 0);
        // 天井が低い所では壁に埋めないよう、降りた位置から飛ばす
        if (level().noCollision(pilot, pilot.getDimensions(pilot.getPose()).makeBoundingBox(at))) {
            pilot.teleportTo(at.x, at.y, at.z);
        }
        Vec3 back = local(0, 0, -0.9).subtract(position());
        pilot.setDeltaMovement(back.x, 1.3, back.z);
        pilot.hurtMarked = true; // 速度を本人の画面へ送る
        pilot.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 140, 0, false, false));
        playSound(Grauwolf.THRUSTER.get(), 3, 1.4F);
    }

    // super は呼ばない
    @Override
    protected void tickDeath() {
        deathTime++;
        if (!(level() instanceof ServerLevel server)) return;
        // 降車が本人の画面に届く前に撃ち出すと打ち消されるので、数 tick 待つ
        if (deathTime == 3 && ejected != null && ejected.isAlive() && !ejected.isPassenger()) launch(ejected);
        if (ejected != null && deathTime > 3 && deathTime < 24) {
            server.sendParticles(ParticleTypes.FLAME, ejected.getX(), ejected.getY(), ejected.getZ(), 8, 0.15, 0.2, 0.15, 0.02);
            server.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, ejected.getX(), ejected.getY() - 0.3, ejected.getZ(), 2, 0.1, 0.1, 0.1, 0.005);
        }
        if (deathTime == 24) playSound(Grauwolf.LAND_METAL.get(), 2, 0.7F);   // 膝が着く
        if (deathTime == 30) playSound(Grauwolf.LAND_METAL.get(), 1.5F, 0.5F); // 胴が沈む
        if (deathTime % (deathTime < 30 ? 4 : 15) == 0) {
            server.sendParticles(ParticleTypes.EXPLOSION, getRandomX(0.8), getY() + 1 + random.nextDouble() * 4,
                    getRandomZ(0.8), 1, 0, 0, 0, 0);
            server.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 3, getZ(), 20, 1, 2, 1, 0.05);
        }
        if (deathTime >= WRECK_TICKS && !isRemoved()) {
            server.sendParticles(ParticleTypes.EXPLOSION_EMITTER, getX(), getY() + 3, getZ(), 2, 1, 1, 1, 0);
            server.sendParticles(ParticleTypes.FLAME, getX(), getY() + 3, getZ(), 80, 0.5, 1, 0.5, 0.3);
            server.sendParticles(ParticleTypes.LAVA, getX(), getY() + 3, getZ(), 30, 1, 1, 1, 0);
            playSound(Grauwolf.DESTROY.get(), 3, 0.7F);
            remove(RemovalReason.KILLED);
        }
    }

    private void sound(SoundEvent event, float volume, float pitch) {
        level().playLocalSound(getX(), getY(), getZ(), event, getSoundSource(), volume, pitch, false);
    }

    @Override
    protected SoundEvent getHurtSound(DamageSource source) {
        return Grauwolf.HURT.get();
    }

    @Override
    protected SoundEvent getDeathSound() {
        return Grauwolf.DESTROY.get();
    }

    private boolean deploying() {
        int stage = entityData.get(DEPLOY);
        return stage == FALLING || stage == LANDED && landedTicks < DEPLOY_READY_TICKS;
    }

    /** 着地の衝撃からの経過 tick。登場中でなければ -1。画面の揺れに使う。 */
    public int impactAge() {
        return entityData.get(DEPLOY) == LANDED ? landedTicks : -1;
    }

    private void tickDeploy() {
        int stage = entityData.get(DEPLOY);
        landedTicks = stage == LANDED ? landedTicks + 1 : 0;
        if (!(level() instanceof ServerLevel server)) return;
        if (stage == FALLING) {
            if (onGround() || isInWater()) {
                entityData.set(DEPLOY, LANDED);
                impact(server);
                return;
            }
            if (tickCount % 2 == 0 && landingY != 0) marker(server);
            if (orbTicks > 0) {
                orb(server);
                return;
            }
            setDeltaMovement(0, -1.5, 0);
            server.sendParticles(Grauwolf.JET.get(), getX(), getY() + 3, getZ(), 14, 0.9, 0.3, 0.9, 0.02);
            server.sendParticles(Grauwolf.DUST.get(), getX(), getY() + 6, getZ(), 4, 0.8, 1, 0.8, 0.02);
            // 地面が近づいたら逆噴射を足元へ吹く
            if (!level().noCollision(this, getBoundingBox().expandTowards(0, -10, 0))) {
                server.sendParticles(Grauwolf.JET.get(), getX(), getY() - 1, getZ(), 40, 1.2, 0.8, 1.2, 0.3);
                server.sendParticles(Grauwolf.DUST.get(), getX(), getY() - 2, getZ(), 10, 1.5, 0.5, 1.5, 0.05);
            }
            if (tickCount % 5 == 1) playSound(Grauwolf.THRUSTER.get(), 3, 0.8F);
        } else if (stage == LANDED) {
            if (landedTicks <= 8) shockwave(server, landedTicks);
            if (landedTicks == 14) { // 片膝のまま起動
                playSound(Grauwolf.BOOT.get(), 2, 0.8F);
                server.sendParticles(ParticleTypes.ELECTRIC_SPARK, getX(), getY() + 3, getZ(), 80, 1.5, 2, 1.5, 0.4);
            }
            if (landedTicks == 18) playSound(Grauwolf.SERVO.get(), 2, 0.6F);          // 立ち上がる
            if (landedTicks == 74) playSound(Grauwolf.LAND_METAL.get(), 1.5F, 0.8F);   // 膝が着く
            if (landedTicks == 80) { // ハッチ
                playSound(Grauwolf.HATCH_OPEN.get(), 2, 0.7F);
                steam();
            }
            if (isVehicle() && rideTicks >= BOARD_TICKS) entityData.set(DEPLOY, NONE);
            // shortcut: 無人のままだと後から近づいた人にも着地が再生される。気になれば時間で NONE に戻す曲を分ける
        }
    }

    // board アニメの区切りに合わせた駆動音
    private void boardingSounds() {
        if (rideTicks == 2) playSound(Grauwolf.SERVO.get(), 1.5F, 0.8F);                    // 手を差し出す
        if (rideTicks == 11) playSound(Grauwolf.GRAB.get(), 1.5F, 0.7F);                     // 握る
        if (rideTicks == 15) playSound(Grauwolf.SERVO.get(), 1.5F, 0.6F);                    // 持ち上げる
        if (rideTicks == BOARD_TICKS) { // 着席してハッチ
            playSound(Grauwolf.HATCH_CLOSE.get(), 2, 0.7F);
            steam();
        }
        if (rideTicks == BOARD_TICKS + 23) playSound(Grauwolf.SERVO.get(), 2, 0.6F);        // 立ち上がる
        if (rideTicks == BOARD_TICKS + 24) playSound(Grauwolf.BOOT.get(), 1, 1);              // 起動
        if (rideTicks == READY_TICKS && isGun(getMainHandItem())) playSound(Grauwolf.SERVO.get(), 1.5F, 1); // 肩の銃へ手を伸ばす
        if (rideTicks == READY_TICKS + DRAW_TICKS / 2 && isGun(getMainHandItem())) playSound(Grauwolf.GRAB.get(), 1.5F, 1);
    }

    private void impact(ServerLevel server) {
        playSound(Grauwolf.LAND.get(), 4, 0.8F);
        playSound(Grauwolf.LAND_METAL.get(), 3, 0.6F);
        playSound(Grauwolf.PUNCH_HIT.get(), 4, 0.5F); // 拳が地面を打つ重低音
        far(server, Grauwolf.GROUND_WAVE.get(), getX(), getY() + 0.15, getZ(), 1, 0, 0);
        BlockState ground = getBlockStateOn();
        for (int i = 0; i < 48; i++) { // 輪になって広がる土煙
            double angle = Math.PI * 2 * i / 48;
            double x = Math.cos(angle);
            double z = Math.sin(angle);
            server.sendParticles(Grauwolf.DUST.get(), getX() + x * 2, getY() + 0.2, getZ() + z * 2,
                    0, x, 0.05, z, 0.7);
            if (!ground.isAir()) {
                server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground),
                        getX() + x * 3, getY() + 0.2, getZ() + z * 3, 6, 0.4, 0.2, 0.4, 0.4);
            }
        }
    }


    // 着地点から外へ広がる地面のめくれ
    private void shockwave(ServerLevel server, int age) {
        BlockState ground = getBlockStateOn();
        if (ground.isAir()) return;
        var option = new BlockParticleOption(ParticleTypes.BLOCK, ground);
        double radius = 2 + age;
        for (int i = 0; i < 32; i++) {
            double angle = Math.PI * 2 * i / 32;
            server.sendParticles(option, getX() + Math.cos(angle) * radius, getY() + 0.3, getZ() + Math.sin(angle) * radius,
                    5, 0.2, 0.4, 0.2, 0.15);
        }
    }

    public boolean boarding() {
        return isVehicle() && rideTicks < BOARD_TICKS;
    }

    public boolean leaving() {
        return isVehicle() && entityData.get(LEAVING);
    }

    /** 肩の銃を取り出して構える進み具合 0〜1。0.5 で手が銃を掴む。 */
    public float gunDraw(float partialTick) {
        if (!isVehicle()) return 0;
        float draw = Mth.clamp((rideTicks + partialTick - READY_TICKS) / DRAW_TICKS, 0, 1);
        // 降りる時は取り出した動きを戻して肩にしまう
        return leaving() ? Math.min(draw, Mth.clamp(1 - (leaveTicks + partialTick) / DRAW_TICKS, 0, 1)) : draw;
    }

    /** 乗り込みの進み具合 0〜1。 */
    public float boardProgress() {
        return Math.min(1, rideTicks / (float) BOARD_TICKS);
    }

    /** 座ってからの tick。乗り込み中は負。 */
    public float bootTicks(float partialTick) {
        return rideTicks - BOARD_TICKS + partialTick;
    }

    void dismountPilot() {
        if (!isVehicle() || rideTicks < READY_TICKS || leaving()) return;
        if (!onGround()) { // 空中や水中は演出なしですぐ降りる
            eject();
            return;
        }
        triggerHeld = leftHeld = false;
        setAiming(false);
        entityData.set(LEAVING, true);
    }

    private void tickLeave() {
        if (leaveTicks == 1) playSound(Grauwolf.SERVO.get(), 2, 0.6F);                                // しゃがむ
        if (leaveTicks == KNEEL_TICKS) { // ハッチが開く
            triggerAnim("punch", "unboard");
            playSound(Grauwolf.HATCH_OPEN.get(), 2, 0.8F);
            steam();
        }
        if (leaveTicks == KNEEL_TICKS + 8) playSound(Grauwolf.SERVO.get(), 1.5F, 0.6F);               // 手で持ち上げる
        if (leaveTicks == LEAVE_TICKS - 11) playSound(Grauwolf.GRAB.get(), 1.5F, 0.7F);               // 手を離す
        if (leaveTicks >= LEAVE_TICKS) eject();
    }

    private void eject() {
        if (getControllingPassenger() instanceof Player pilot) {
            dismounting = true;
            pilot.stopRiding();
            dismounting = false;
        }
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(SNEAKING, false);
        builder.define(GUARDING, false);
        builder.define(LEAVING, false);
        builder.define(PAINT, "");
        builder.define(STICKERS, "");
        builder.define(FUEL, FUEL_MAX);
        builder.define(HIDDEN, false);
        builder.define(DEPLOY, NONE);
        builder.define(STANDING, false);
        builder.define(LEFT_PHASE, "NOT_RELOADING");
        builder.define(LEFT_COUNTDOWN, -1L);
    }

    // 燃料は移動した tick だけ減る。満タンで歩き 10 分、ダッシュ 5 分
    public static final int FUEL_MAX = 12000;
    private static final int FUEL_PER_CELL = FUEL_MAX / 2;
    private Vec3 fuelFrom;

    public float fuel() {
        return entityData.get(FUEL) / (float) FUEL_MAX;
    }

    private boolean outOfFuel(Player pilot) {
        return entityData.get(FUEL) <= 0 && !pilot.hasInfiniteMaterials();
    }

    private void burnFuel() {
        Vec3 from = fuelFrom;
        fuelFrom = position();
        if (from == null || !(getControllingPassenger() instanceof Player pilot) || pilot.hasInfiniteMaterials()) return;
        double moved = from.subtract(position()).horizontalDistance();
        if (moved > 0.01) entityData.set(FUEL, Math.max(entityData.get(FUEL) - (moved > 0.25 ? 2 : 1), 0));
    }

    /** 貼ってあるステッカー（スロット名 → 種類、貼った順）。 */
    public java.util.Map<String, Stickers> stickers() {
        return Stickers.parse(entityData.get(STICKERS));
    }

    public String paint() {
        return entityData.get(PAINT);
    }

    @Override
    public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putString("Paint", paint());
        tag.putString("Stickers", entityData.get(STICKERS));
        tag.putInt("Fuel", entityData.get(FUEL));
        tag.putBoolean("Standing", entityData.get(STANDING));
    }

    @Override
    public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        entityData.set(PAINT, tag.getString("Paint"));
        entityData.set(STICKERS, tag.getString("Stickers"));
        entityData.set(STANDING, tag.getBoolean("Standing"));
        if (tag.contains("Fuel")) entityData.set(FUEL, tag.getInt("Fuel")); // 燃料がなかった頃の機体は満タン
    }

    public void setSneaking(boolean value) {
        entityData.set(SNEAKING, value);
    }

    public boolean sneaking() {
        return isVehicle() && entityData.get(SNEAKING);
    }

    private boolean busy() {
        return rideTicks < READY_TICKS || leaving() || (!dashJump && jumpTicks > 0 && jumpTicks < WINDUP_TICKS);
    }

    private boolean triggerHeld; // サーバーのみ
    private boolean leftHeld;    // 単発の銃は左右で引き直しが別
    private boolean aiming;
    private Object[] leftState;  // 左手の銃の TaCZ の状態
    private boolean leftActive;  // その状態を使っている間は getMainHandItem も左手の銃を返す

    private static final ThreadLocal<GrauwolfEntity> LEFT = new ThreadLocal<>();

    /** 左手で撃っている最中に積まれた TaCZ の繰り返し（バースト）は、後の回も左手の状態で走らせる。 */
    public static BooleanSupplier keepHand(BooleanSupplier task) {
        GrauwolfEntity mech = LEFT.get();
        if (mech == null) return task;
        return () -> {
            boolean[] more = {false};
            mech.left(() -> more[0] = task.getAsBoolean());
            return more[0];
        };
    }

    boolean leftActive() {
        return leftActive;
    }

    // TaCZ は利き手の銃と 1 組の状態しか見ないので、両方を左手のものに差し替えて呼ぶ
    private void left(Runnable action) {
        if (leftActive) { // バーストの 1 発目は撃っている最中にここへ戻ってくる
            action.run();
            return;
        }
        if (leftState == null) leftState = MechGun.newState(this);
        if (leftState == null) return;
        MechGun.swap(this, leftState);
        leftActive = true;
        LEFT.set(this);
        try {
            action.run();
        } finally {
            LEFT.remove();
            leftActive = false;
            MechGun.swap(this, leftState);
        }
    }

    @Override
    public ItemStack getItemBySlot(EquipmentSlot slot) {
        return super.getItemBySlot(leftActive && slot == EquipmentSlot.MAINHAND ? EquipmentSlot.OFFHAND : slot);
    }

    private boolean leftTurn; // 次に撃つのは左手
    private int shotGap;      // 左右を交互に撃つ間隔の残り tick

    private void fire() {
        if (shotGap > 0) {
            shotGap--;
            return;
        }
        if (gunDraw(0) < 1 || !(getControllingPassenger() instanceof Player pilot)) return;
        boolean first = leftTurn && isGun(getOffhandItem());
        if (!fire(first, pilot)) fire(!first, pilot);
    }

    // この手の番を使ったら true（撃った、または次弾待ち）。弾切れやリロード中はもう片方に回す
    private boolean fire(boolean left, Player pilot) {
        ItemStack gun = left ? getOffhandItem() : getMainHandItem();
        if (!(left ? leftHeld : triggerHeld) || !isGun(gun)) return false;
        boolean dual = isGun(getOffhandItem());
        String[] result = {null};
        Runnable shot = () -> {
            result[0] = MechGun.shoot(this, pilot);
            // 2 丁の間隔は撃った銃の連射間隔の半分
            if (dual && "SUCCESS".equals(result[0])) shotGap = Math.max(0, Math.round(MechGun.cooldown(this) / 100F) - 1);
        };
        if (left) left(shot);
        else shot.run();
        if (result[0] == null) { // TaCZ を呼べない
            triggerHeld = leftHeld = false;
            return true;
        }
        if (!result[0].equals("SUCCESS")) return result[0].equals("COOL_DOWN");
        leftTurn = !left;
        // 単発とバーストは引き直すまで次を撃たない。2 丁とも単発なら 1 クリックで片方だけ
        if (!MechGun.auto(gun)) {
            if (left) leftHeld = false;
            else triggerHeld = false;
            if (!MechGun.auto(left ? getMainHandItem() : getOffhandItem())) triggerHeld = leftHeld = false;
        }
        return true;
    }

    void setTrigger(boolean held) {
        triggerHeld = leftHeld = held;
    }

    /** 盾を構えているか（全員に同期）。 */
    public boolean guarding() {
        return entityData.get(GUARDING) && PackWeapons.shield(getMainHandItem());
    }

    private int guardTicks;
    private long nextFlash;

    void setAiming(boolean value) {
        // 盾を持つ時の右クリックは構え。降りた時の解除もここを通る
        entityData.set(GUARDING, value && PackWeapons.shield(getMainHandItem()));
        if (aiming == value || (value && !isGun(getMainHandItem()))) return;
        aiming = value;
        MechGun.aim(this, value);
        if (isGun(getOffhandItem())) left(() -> MechGun.aim(this, value));
    }

    Vec3 muzzle;    // 機体の位置から銃口まで。まだ届いていなければ null
    Vec3 leftMuzzle;
    Vec3 muzzleEye; // 機体の位置から操縦者の目まで

    /** 弾の出発点を銃口にして、照準（操縦者の視線の先）へ向け直す。ばらけは保つ。 */
    void fromMuzzle(Projectile bullet) {
        Vec3 muzzle = leftActive ? leftMuzzle : this.muzzle;
        if (muzzle == null || !(getControllingPassenger() instanceof Player pilot)) return;
        Vec3 eye = position().add(muzzleEye);
        Vec3 from = position().add(muzzle);
        // 銃口が壁の向こうなら、壁抜けにならないように元のまま撃つ
        if (level().clip(new ClipContext(eye, from, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this))
                .getType() != HitResult.Type.MISS) return;
        Vec3 view = pilot.getViewVector(1);
        Vec3 end = eye.add(view.scale(128));
        Vec3 target = level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this))
                .getLocation();
        var hit = ProjectileUtil.getEntityHitResult(level(), pilot, eye, target, new AABB(eye, target).inflate(1),
                e -> e.isPickable() && e != this && !(e instanceof PartEntity<?> part && part.getParent() == this));
        if (hit != null) target = hit.getLocation();
        bullet.setPos(from);
        // 銃口より手前の的には向け直せないので、向きはそのまま
        if (target.distanceTo(eye) <= from.distanceTo(eye) + 1) return;
        var turn = new Quaternionf().rotationTo(view.toVector3f(), target.subtract(from).normalize().toVector3f());
        bullet.setDeltaMovement(new Vec3(turn.transform(bullet.getDeltaMovement().toVector3f())));
    }

    void reloadGun() {
        if (isGun(getMainHandItem())) MechGun.reload(this);
        if (isGun(getOffhandItem())) left(() -> MechGun.reload(this));
    }

    // 描画側だけが使うリロードの進み具合
    /** 描画側で撃ったのを知る。弾が減ったのを撃ったと見なす。 */
    public static final class Recoil {
        private int ammo;
        public int shots; // 撃ったのを見つけた回数

        private void tick(ItemStack stack) {
            var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
            int now = data.getInt("GunCurrentAmmoCount") + (data.getBoolean("HasBulletInBarrel") ? 1 : 0);
            if (now < ammo && isGun(stack)) shots++;
            ammo = now;
        }
    }

    public final Recoil rightRecoil = new Recoil(), leftRecoil = new Recoil();

    public static final class ReloadAnim {
        public String phase = "";
        public long total;
        public float down, reach; // reach: 左手を TaCZ の左手の位置へ寄せる割合
    }

    public final ReloadAnim rightReload = new ReloadAnim(), leftReload = new ReloadAnim();

    private static final EntityDataAccessor<String> LEFT_PHASE =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Long> LEFT_COUNTDOWN =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.LONG);

    void syncLeftReload(String phase, long countdown) {
        entityData.set(LEFT_PHASE, phase);
        entityData.set(LEFT_COUNTDOWN, countdown);
    }

    public String leftReloadPhase() {
        return entityData.get(LEFT_PHASE);
    }

    public long leftReloadCountdown() {
        return entityData.get(LEFT_COUNTDOWN);
    }

    /** TaCZ の銃か。ガンパックの銃もすべてこの 1 アイテム。API は使わないので未導入でも動く。 */
    public static boolean isGun(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("tacz:modern_kinetic_gun");
    }

    @Override
    protected void tickRidden(Player player, Vec3 input) {
        super.tickRidden(player, input);
        // 重い機体: 移動中か、視線が大きく外れた時だけ、ゆっくり向きを合わせる（コックピットで見回せる）
        float diff = Mth.wrapDegrees(player.getYRot() - getYRot());
        if (!freeLook && rideTicks >= READY_TICKS && !leaving() && (throttle != 0 || player.zza != 0 || Math.abs(diff) > 50)) {
            setYRot(Mth.approachDegrees(getYRot(), player.getYRot(), 3));
        }
        yRotO = getYRot();
        yBodyRot = yHeadRot = getYRot();

        if (jumpTicks == 0 && jumpInput && onGround() && !swimming() && !busy() && !sneaking() && !outOfFuel(player)) {
            jumpTicks = 1;
            dashJump = dashInput && throttle > 0.5F;
        } else if (jumpTicks > 0) {
            jumpTicks++;
            if (jumpTicks == WINDUP_TICKS) {
                // 踏み切りの tick は地面の摩擦で勢いが半減するので、前へ押し足す
                Vec3 boost = dashJump ? Vec3.directionFromRotation(0, getYRot()).scale(0.5) : Vec3.ZERO;
                setDeltaMovement(getDeltaMovement().x + boost.x, 0.75, getDeltaMovement().z + boost.z);
                hasImpulse = true;
            } else if (jumpTicks > WINDUP_TICKS + 6 && onGround()) {
                jumpTicks = 0;
            }
        }
    }

    @Override
    protected Vec3 getRiddenInput(Player player, Vec3 input) {
        boolean stopped = busy() || outOfFuel(player);
        float target = stopped ? 0 : player.zza > 0 ? 1 : player.zza < 0 ? -0.5F : 0;
        throttle = Mth.approach(throttle, target, 0.08F);
        return new Vec3(stopped ? 0 : player.xxa * 0.7F, 0, throttle);
    }

    @Override
    protected float getRiddenSpeed(Player player) {
        if (sneaking() && !swimming()) return 0.045F;
        return dashInput && throttle > 0 ? 0.21F : 0.09F;
    }

    @Override
    public boolean causeFallDamage(float distance, float multiplier, DamageSource source) {
        return false;
    }

    // コックピットの目の位置（地上 6.9、後ろ 0.55）から逆算。立ち上がり中は腰の高さに追従する
    @Override
    protected Vec3 getPassengerAttachmentPoint(Entity passenger, EntityDimensions dimensions, float partialTick) {
        Vec3 seat = seat();
        // 降車中は乗り込みの道筋を逆にたどり、最後は降車位置へ置く
        double t = leaving() ? LEAVE_TICKS - leaveTicks : rideTicks;
        if (t >= BOARD_TICKS) return seat;
        // 乗り込み中: 差し出された手へ寄る → 手に乗って持ち上がる → ハッチから座席へ
        Vec3 reach = HAND_REACH.yRot(-getYRot() * Mth.DEG_TO_RAD);
        Vec3 lift = HAND_LIFT.yRot(-getYRot() * Mth.DEG_TO_RAD);
        Vec3 ground = leaving() ? new Vec3(0, 0, 4).yRot(-getYRot() * Mth.DEG_TO_RAD) : boardFrom;
        if (t <= 10) return ground.lerp(reach, ease(t, 0, 10));
        if (t <= 26) return reach.lerp(lift, ease(t, 14, 26));
        return lift.lerp(seat, ease(t, 30, BOARD_TICKS));
    }

    private double ease(int from, int to) {
        return ease(rideTicks, from, to);
    }

    private static double ease(double tick, int from, int to) {
        return Mth.smoothstep(Mth.clamp((tick - from) / (to - from), 0, 1));
    }

    private Vec3 seat() {
        // 描画している側では実際の姿勢に合わせる
        if (seatOffset != null) {
            return new Vec3(0, 5.98, -0.55).add(seatOffset).yRot(-getYRot() * Mth.DEG_TO_RAD);
        }
        double crouched = 1 - Mth.smoothstep(Mth.clamp((rideTicks - BOARD_TICKS - 23) / 28.0, 0, 1));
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
            // 降車のしゃがみは 2.1 秒の曲を KNEEL_TICKS に収める
            return raw == EMPTY && mech.leaving() ? 1.5 : raw == WALK ? 1.4 : raw == DASH ? 1.2 : raw == STRAFE_RIGHT || raw == STRAFE_LEFT ? 1.1 : 1.0;
        }));
        AnimationController<GrauwolfEntity> punch = new AnimationController<>(this, "punch", 2, state -> PlayState.STOP);
        for (String name : new String[] {"punch_right", "punch_left", "slash", "slash_back", "stab", "board", "unboard"}) {
            punch.triggerableAnim(name, RawAnimation.begin().thenPlay(name));
        }
        punch.setAnimationSpeedHandler(mech -> swingSpeed(punch));
        controllers.add(punch);
        AnimationController<GrauwolfEntity> legs = new AnimationController<>(this, "attack_legs", 2, this::attackLegs);
        legs.setAnimationSpeedHandler(mech -> swingSpeed(legs));
        controllers.add(legs);
    }

    // 立ち止まって攻撃している間は脚も踏み込む。歩き出したら歩きの脚に戻す
    private PlayState attackLegs(AnimationState<GrauwolfEntity> state) {
        var punch = cache.getManagerForId(getId()).getAnimationControllers().get("punch");
        var playing = punch.getCurrentAnimation();
        boolean still = onGround() && !swimming() && !sneaking() && Math.hypot(getX() - xo, getZ() - zo) < 0.03;
        String name = punching() && playing != null ? playing.animation().name() : "";
        if (!still || mining() || !(name.startsWith("punch_") || name.startsWith("slash") || name.equals("stab"))) {
            state.getController().forceAnimationReset(); // 次の攻撃で頭から流し直す
            return PlayState.STOP;
        }
        return state.setAndContinue(RawAnimation.begin().thenPlay(name + "_legs"));
    }

    private PlayState animate(AnimationState<GrauwolfEntity> state) {
        if (isDeadOrDying()) { // shortcut: 空席でしゃがんでいた機体も一度起き上がってから崩れる
            state.getController().transitionLength(2);
            return state.setAndContinue(DESTROYED);
        }
        if (!isVehicle() || boarding() || leaving()) {
            int stage = entityData.get(DEPLOY);
            state.getController().transitionLength(leaving() ? 2 : stage == NONE ? 8 : 2);
            if (stage == FALLING) return state.setAndContinue(DEPLOY_FALL);
            if (stage == LANDED) return state.setAndContinue(DEPLOY_LAND);
            return state.setAndContinue(!isVehicle() && entityData.get(STANDING) ? STAND_UP : EMPTY);
        }
        // 補間の分だけ長く見ないと、立ち上がりの終わりが切れる
        if (rideTicks < READY_TICKS + 8) return state.setAndContinue(STAND_UP);
        if (swimming() && !onGround()) {
            state.getController().transitionLength(8);
            gait = 0;
            return state.setAndContinue(Math.hypot(getX() - xo, getZ() - zo) > 0.03 ? SWIM : SWIM_IDLE);
        }
        boolean jumping = jumpTicks > 0 || airTicks > 4;
        // 踏み切りと着地は短い動きなので、補間を短くする
        state.getController().transitionLength(jumping || landTicks > 0 ? 2 : 8);
        // 他人の画面には踏み切りの情報が無いので、直前に走っていたかで選ぶ
        if (jumping) return state.setAndContinue((jumpTicks > 0 ? dashJump : gait == 2) ? DASH_JUMP : JUMP);
        if (landTicks > 0 && Math.hypot(getX() - xo, getZ() - zo) < 0.03) return state.setAndContinue(LAND);

        boolean sneak = sneaking();
        // 操縦中は入力を離したら静止へ直行する（減速中に歩きが挟まり直さない）。閾値は行き来しないよう上下で変える
        double speed = Math.hypot(getX() - xo, getZ() - zo) * 20;
        boolean released = getControllingPassenger() instanceof Player pilot && pilot.isLocalPlayer()
                && pilot.zza == 0 && pilot.xxa == 0;
        if (released || speed < (gait != 0 ? 0.5 : sneak ? 0.6 : 1.2)) gait = 0;
        else gait = speed > (gait == 2 ? 4.5 : 6) ? 2 : 1;
        // shortcut: 後退も前進の歩きを流す。気になるなら逆再生の walk_back を追加
        if (sneak) return state.setAndContinue(gait == 0 ? SNEAK : SNEAK_WALK);
        if (gait != 0) {
            // 機体から見て右向きの移動量。前後より大きければ横歩き
            double yaw = getYRot() * Mth.DEG_TO_RAD, dx = getX() - xo, dz = getZ() - zo;
            double right = -dx * Math.cos(yaw) - dz * Math.sin(yaw);
            double ahead = dz * Math.cos(yaw) - dx * Math.sin(yaw);
            if (Math.abs(right) > Math.abs(ahead)) return state.setAndContinue(right > 0 ? STRAFE_RIGHT : STRAFE_LEFT);
        }
        if (gait == 2) return state.setAndContinue(DASH);
        if (gait == 1) return state.setAndContinue(WALK);
        return PlayState.STOP;
    }
    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return cache;
    }
}
