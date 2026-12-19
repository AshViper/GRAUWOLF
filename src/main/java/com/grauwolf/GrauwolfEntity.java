package com.grauwolf;

import net.minecraft.sounds.SoundSource;
import net.minecraft.sounds.SoundEvent;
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
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import javax.annotation.Nullable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.entity.PartEntity;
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
    private static final RawAnimation SNEAK_WALK = RawAnimation.begin().thenLoop("sneak_walk");

    // ストレートの時刻（tick、補間 2 tick 込み）: 腕が伸び切る、次を打てる、動き終わる
    private static final int PUNCH_HIT_TICK = 9, PUNCH_CHAIN_TICK = 13, PUNCH_END_TICK = 18;
    private static final float PUNCH_DAMAGE = 16;
    private static final double PUNCH_REACH = 7, PUNCH_HALF_WIDTH = 2.5;
    private static final int BOARD_TICKS = 36;   // 手で持ち上げられて座るまで（board アニメの長さ）。この間はしゃがんだまま
    // しゃがみ姿勢で board アニメの手がある位置（機体基準、+Z が正面）
    private static final Vec3 HAND_REACH = new Vec3(-0.4, 3.2, 1.8);
    private static final Vec3 HAND_LIFT = new Vec3(-0.2, 4.6, 2.1);
    private static final int STAND_TICKS = 60;   // stand_up の長さ
    private static final int READY_TICKS = BOARD_TICKS + STAND_TICKS;
    // 登場の段階（全員に同期）。着地後は乗り込み終わるまで LANDED のまま（途中で無人の曲に戻すと膝つきをやり直す）
    private static final EntityDataAccessor<Integer> DEPLOY =
            SynchedEntityData.defineId(GrauwolfEntity.class, EntityDataSerializers.INT);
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
    private int nextDamageVoice; // 被弾の声を次に出せる tickCount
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
    private int gait; // 直前の移動アニメ 0:静止 1:歩き 2:ダッシュ
    /** 描画中の胴体の揺れ。操縦者のクライアントだけが持つ。 */
    public Vec3 seatOffset;
    private final GrauwolfPart[] parts;
    boolean dismounting; // 降車キーでの降車中（Shift を押していても通す）

    public GrauwolfEntity(EntityType<? extends Mob> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        setDropChance(EquipmentSlot.MAINHAND, 2); // 持たせた銃は必ず返る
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
        if (!isVehicle() || sneaking()) return 1;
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
        if (isVehicle() || deploying()) return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        ItemStack mine = getMainHandItem();
        boolean give = isGun(held);
        if (give || (player.isSecondaryUseActive() && hand == InteractionHand.MAIN_HAND && held.isEmpty() && !mine.isEmpty())) {
            // 銃を持って右クリックで持たせる（持ち替え）。素手で Shift 右クリックで返してもらう
            if (!level().isClientSide) {
                setItemSlot(EquipmentSlot.MAINHAND, give ? held.copyWithCount(1) : ItemStack.EMPTY);
                // split だとクリエイティブではバニラが個数を戻して手元にも残る。手のスロットごと差し替える
                if (give) player.setItemInHand(hand, ItemStack.EMPTY);
                if (!mine.isEmpty()) player.getInventory().placeItemBackInInventory(mine);
                if (give) MechGun.draw(this);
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

    @Override
    public void tick() {
        super.tick();
        tickDeploy();
        if (level().isClientSide) {
            movementSounds();
            stepSounds();
            bodyEffects();
        }
        float crouch = crouchAmount();
        for (GrauwolfPart part : parts) part.follow(crouch);
        if (isVehicle()) {
            rideTicks++;
            if (!level().isClientSide) boardingSounds();
        } else {
            rideTicks = 0;
            jumpTicks = 0;
            throttle = 0;
            punchTicks = 0;
            if (!level().isClientSide) {
                triggerHeld = false;
                setAiming(false);
            }
            dashInput = jumpInput = false;
            if (!level().isClientSide) setSneaking(false);
            seatOffset = null;
            gait = 0;
        }
        if (!level().isClientSide && triggerHeld && !boarding() && isGun(getMainHandItem())
                && getControllingPassenger() instanceof Player pilot) {
            triggerHeld = MechGun.shoot(this, pilot);
        }
        if (!level().isClientSide && punchTicks > 0) {
            if (++punchTicks == PUNCH_HIT_TICK && getControllingPassenger() instanceof Player pilot) punchHit(pilot);
            if (punchQueued && punchTicks >= PUNCH_CHAIN_TICK) startPunch();
            else if (punchTicks > PUNCH_END_TICK) punchTicks = 0;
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

    /** 描画側: 腕を振っている最中か。 */
    public boolean punching() {
        return cache.getManagerForId(getId()).getAnimationControllers().get("punch").getAnimationState()
                != AnimationController.State.STOPPED;
    }

    void punch() {
        if (rideTicks < READY_TICKS) return;
        if (punchTicks == 0 || punchTicks >= PUNCH_CHAIN_TICK) startPunch();
        else punchQueued = true; // 打っている途中の連打は次の 1 発として予約
    }

    // 右と左を交互に出す
    private void startPunch() {
        punchTicks = 1;
        punchQueued = false;
        triggerAnim("punch", leftNext ? "punch_left" : "punch_right");
        playSound(Grauwolf.PUNCH_SWING.get(), 1.5F, 0.8F);
        leftNext = !leftNext;
    }
    // 照準の向き（機体の正面から 50° まで）の前方にいる生き物すべてを殴る
    private void punchHit(Player pilot) {
        float yaw = getYRot() + Mth.clamp(Mth.wrapDegrees(pilot.getYRot() - getYRot()), -50, 50);
        Vec3 forward = Vec3.directionFromRotation(0, yaw);
        for (LivingEntity target : level().getEntitiesOfClass(LivingEntity.class,
                getBoundingBox().inflate(PUNCH_REACH, 0, PUNCH_REACH), e -> e != this && e != pilot && e.isAlive())) {
            Vec3 to = target.position().subtract(position());
            double ahead = to.x * forward.x + to.z * forward.z;
            double side = Math.abs(to.x * forward.z - to.z * forward.x);
            double half = target.getBbWidth() / 2;
            if (ahead < 0 || ahead - half > PUNCH_REACH || side - half > PUNCH_HALF_WIDTH) continue;
            if (target.hurt(damageSources().playerAttack(pilot), PUNCH_DAMAGE)) {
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
        boardFrom = passenger.position().add(passenger.getVehicleAttachmentPoint(this)).subtract(position());
        super.addPassenger(passenger);
        if (!level().isClientSide && passenger instanceof Player) triggerAnim("punch", "board");
    }

    // 召喚（卵かコマンド）した時は上空から降ってくる。天井があれば空いている高さまで
    @Override
    public SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, MobSpawnType type,
                                        @Nullable SpawnGroupData data) {
        int height = 0;
        while (height < DEPLOY_HEIGHT && level.noCollision(this, getBoundingBox().move(0, height + 1, 0))) height++;
        if (height > 3) {
            setPos(getX(), getY() + height, getZ());
            entityData.set(DEPLOY, FALLING);
        }
        return super.finalizeSpawn(level, difficulty, type, data);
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

    // 倒れている間は小爆発を重ね、最後に大きく吹き飛ぶ
    @Override
    protected void tickDeath() {
        if (level() instanceof ServerLevel server) {
            if (deathTime % 4 == 0) {
                server.sendParticles(ParticleTypes.EXPLOSION, getRandomX(0.8), getY() + 1 + random.nextDouble() * 5,
                        getRandomZ(0.8), 1, 0, 0, 0, 0);
                server.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 3, getZ(), 20, 1, 2, 1, 0.05);
            }
            if (deathTime == 19) {
                server.sendParticles(ParticleTypes.EXPLOSION_EMITTER, getX(), getY() + 3, getZ(), 2, 1, 1, 1, 0);
                server.sendParticles(ParticleTypes.FLAME, getX(), getY() + 3, getZ(), 80, 0.5, 1, 0.5, 0.3);
                server.sendParticles(ParticleTypes.LAVA, getX(), getY() + 3, getZ(), 30, 1, 1, 1, 0);
            }
        }
        super.tickDeath();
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
            setDeltaMovement(0, -1.1, 0);
            if (tickCount == 2) say(Grauwolf.VOICE_DROP.get());
            server.sendParticles(ParticleTypes.FLAME, getX(), getY() + 3, getZ(), 12, 0.9, 0.3, 0.9, 0.02);
            server.sendParticles(ParticleTypes.LARGE_SMOKE, getX(), getY() + 6, getZ(), 8, 0.8, 1, 0.8, 0.02);
            if (tickCount % 5 == 1) playSound(Grauwolf.THRUSTER.get(), 3, 0.8F);
        } else if (stage == LANDED) {
            if (landedTicks == 34) playSound(Grauwolf.SERVO.get(), 2, 0.6F);          // 立て直す
            if (landedTicks == 74) playSound(Grauwolf.LAND_METAL.get(), 1.5F, 0.8F);   // 膝が着く
            if (landedTicks == 80) { // ハッチ
                playSound(Grauwolf.HATCH_OPEN.get(), 2, 0.7F);
                steam();
            }
            if (landedTicks == 90 && !isVehicle()) say(Grauwolf.VOICE_HATCH.get());
            if (isVehicle() && rideTicks >= BOARD_TICKS) entityData.set(DEPLOY, NONE);
            // shortcut: 無人のままだと後から近づいた人にも着地が再生される。気になれば時間で NONE に戻す曲を分ける
        }
    }

    // 声は機体に追従させる（走っていても遠ざからない）
    private void say(SoundEvent voice) {
        level().playSound(null, this, voice, SoundSource.NEUTRAL, 2, 1);
    }

    @Override
    protected void removePassenger(Entity passenger) {
        super.removePassenger(passenger);
        if (!level().isClientSide && passenger instanceof Player) {
            playSound(Grauwolf.HATCH_OPEN.get(), 2, 0.8F);
            steam();
        }
        if (!level().isClientSide && passenger instanceof Player && isAlive()) say(Grauwolf.VOICE_DISMOUNT.get());
    }

    // 耐久の警告は境目をまたいだ時に 1 回、ただの被弾は間隔を空ける。無人の時は黙る
    @Override
    public boolean hurt(DamageSource source, float amount) {
        float before = getHealth() / getMaxHealth();
        boolean hurt = super.hurt(source, amount);
        if (!hurt || level().isClientSide || !isVehicle() || !isAlive()) return hurt;
        float after = getHealth() / getMaxHealth();
        SoundEvent voice = before > 0.1F && after <= 0.1F ? Grauwolf.VOICE_CRITICAL.get()
                : before > 0.3F && after <= 0.3F ? Grauwolf.VOICE_WARNING.get()
                : tickCount >= nextDamageVoice ? Grauwolf.VOICE_DAMAGE.get() : null;
        if (voice != null) {
            say(voice);
            nextDamageVoice = tickCount + 200;
        }
        return hurt;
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
        if (rideTicks == BOARD_TICKS + 30) say(Grauwolf.VOICE_PILOT.get());
        if (rideTicks == READY_TICKS + 10) say(Grauwolf.VOICE_READY.get());
    }

    private void impact(ServerLevel server) {
        playSound(Grauwolf.LAND.get(), 4, 0.8F);
        playSound(Grauwolf.LAND_METAL.get(), 3, 0.6F);
        server.sendParticles(ParticleTypes.EXPLOSION, getX(), getY() + 0.5, getZ(), 6, 1.5, 0.2, 1.5, 0);
        BlockState ground = getBlockStateOn();
        for (int i = 0; i < 48; i++) { // 輪になって広がる土煙
            double angle = Math.PI * 2 * i / 48;
            double x = Math.cos(angle);
            double z = Math.sin(angle);
            server.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, getX() + x * 2, getY() + 0.2, getZ() + z * 2,
                    0, x, 0.05, z, 0.18);
            if (!ground.isAir()) {
                server.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground),
                        getX() + x * 3, getY() + 0.2, getZ() + z * 3, 6, 0.4, 0.2, 0.4, 0.4);
            }
        }
    }

    public boolean boarding() {
        return isVehicle() && rideTicks < BOARD_TICKS;
    }

    /** 乗り込みの進み具合 0〜1。 */
    public float boardProgress() {
        return Math.min(1, rideTicks / (float) BOARD_TICKS);
    }

    /** 座ってからの tick。乗り込み中は負。 */
    public float bootTicks(float partialTick) {
        return rideTicks - BOARD_TICKS + partialTick;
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
        builder.define(DEPLOY, NONE);
    }

    public void setSneaking(boolean value) {
        entityData.set(SNEAKING, value);
    }

    public boolean sneaking() {
        return isVehicle() && entityData.get(SNEAKING);
    }

    private boolean busy() {
        return rideTicks < READY_TICKS || landTicks > 0 || (!dashJump && jumpTicks > 0 && jumpTicks < WINDUP_TICKS);
    }

    private boolean triggerHeld; // サーバーのみ
    private boolean aiming;

    void setTrigger(boolean held) {
        triggerHeld = held;
    }

    void setAiming(boolean value) {
        if (aiming == value || (value && !isGun(getMainHandItem()))) return;
        aiming = value;
        MechGun.aim(this, value);
    }

    void reloadGun() {
        if (isGun(getMainHandItem())) MechGun.reload(this);
    }

    // 描画側だけが使うリロードの進み具合
    public String reloadPhase = "";
    public long reloadTotal;
    public float reloadDown, reloadTilt;

    /** TaCZ の銃か。ガンパックの銃もすべてこの 1 アイテム。API は使わないので未導入でも動く。 */
    public static boolean isGun(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("tacz:modern_kinetic_gun");
    }

    @Override
    protected void tickRidden(Player player, Vec3 input) {
        super.tickRidden(player, input);
        // 重い機体: 移動中か、視線が大きく外れた時だけ、ゆっくり向きを合わせる（コックピットで見回せる）
        float diff = Mth.wrapDegrees(player.getYRot() - getYRot());
        if (rideTicks >= READY_TICKS && (throttle != 0 || player.zza != 0 || Math.abs(diff) > 50)) {
            setYRot(Mth.approachDegrees(getYRot(), player.getYRot(), 3));
        }
        yRotO = getYRot();
        yBodyRot = yHeadRot = getYRot();

        if (jumpTicks == 0 && jumpInput && onGround() && !busy() && !sneaking()) {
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
        float target = busy() ? 0 : player.zza > 0 ? 1 : player.zza < 0 ? -0.5F : 0;
        throttle = Mth.approach(throttle, target, 0.08F);
        return new Vec3(busy() ? 0 : player.xxa * 0.7F, 0, throttle);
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
        Vec3 seat = seat();
        if (rideTicks >= BOARD_TICKS) return seat;
        // 乗り込み中: 差し出された手へ寄る → 手に乗って持ち上がる → ハッチから座席へ
        Vec3 reach = HAND_REACH.yRot(-getYRot() * Mth.DEG_TO_RAD);
        Vec3 lift = HAND_LIFT.yRot(-getYRot() * Mth.DEG_TO_RAD);
        if (rideTicks <= 10) return boardFrom.lerp(reach, ease(0, 10));
        if (rideTicks <= 26) return reach.lerp(lift, ease(14, 26));
        return lift.lerp(seat, ease(30, BOARD_TICKS));
    }

    private double ease(int from, int to) {
        return Mth.smoothstep(Mth.clamp((rideTicks - from) / (double) (to - from), 0, 1));
    }

    private Vec3 seat() {
        // 操縦者の画面では実際の姿勢に合わせる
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
            return raw == WALK ? 1.4 : raw == DASH ? 1.2 : raw == STRAFE_RIGHT || raw == STRAFE_LEFT ? 1.1 : 1.0;
        }));
        AnimationController<GrauwolfEntity> punch = new AnimationController<>(this, "punch", 2, state -> PlayState.STOP);
        for (String name : new String[] {"punch_right", "punch_left", "board"}) {
            punch.triggerableAnim(name, RawAnimation.begin().thenPlay(name));
        }
        controllers.add(punch);
    }

    private PlayState animate(AnimationState<GrauwolfEntity> state) {
        if (!isVehicle() || boarding()) {
            int stage = entityData.get(DEPLOY);
            state.getController().transitionLength(stage == NONE ? 8 : 2);
            if (stage == FALLING) return state.setAndContinue(DEPLOY_FALL);
            return state.setAndContinue(stage == LANDED ? DEPLOY_LAND : EMPTY);
        }
        // 補間の分だけ長く見ないと、立ち上がりの終わりが切れる
        if (rideTicks < READY_TICKS + 8) return state.setAndContinue(STAND_UP);
        boolean jumping = jumpTicks > 0 || airTicks > 4;
        // 踏み切りと着地は短い動きなので、補間を短くする
        state.getController().transitionLength(jumping || landTicks > 0 ? 2 : 8);
        // 他人の画面には踏み切りの情報が無いので、直前に走っていたかで選ぶ
        if (jumping) return state.setAndContinue((jumpTicks > 0 ? dashJump : gait == 2) ? DASH_JUMP : JUMP);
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
