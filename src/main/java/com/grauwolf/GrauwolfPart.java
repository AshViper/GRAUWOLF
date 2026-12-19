package com.grauwolf;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.SynchedEntityData;
import net.neoforged.neoforge.entity.PartEntity;

/** モデルの cube 1 個分の当たり判定。cube の回転も含めて判定する。 */
public class GrauwolfPart extends PartEntity<GrauwolfEntity> {
    private static final float PX = 1.0875F / 16;

    private final Hitboxes.Cube cube;
    private AABB local; // 機体の位置からの相対。Entity の初期化中は null

    GrauwolfPart(GrauwolfEntity parent, Hitboxes.Cube cube) {
        super(parent);
        this.cube = cube;
    }

    /** crouch は 0(直立)〜1(しゃがみ)。 */
    void follow(float crouch) {
        GrauwolfEntity mech = getParent();
        float yaw = -mech.getYRot() * ((float) Math.PI / 180);
        float sin = Mth.sin(yaw), cos = Mth.cos(yaw);
        Vec3[] c = new Vec3[8];
        Vector3f p = new Vector3f();
        for (int i = 0; i < 8; i++) {
            cube.stand()[i].lerp(cube.crouch()[i], crouch, p);
            c[i] = new Vec3((p.x * cos - p.z * sin) * PX, p.y * PX, (-p.z * cos - p.x * sin) * PX);
        }
        local = ObbBox.of(c[0], c[1].subtract(c[0]), c[2].subtract(c[0]), c[4].subtract(c[0]));
        xo = xOld = getX();
        yo = yOld = getY();
        zo = zOld = getZ();
        setPos(mech.position());
    }

    // 寸法は正方形の底面しか表せないので、箱を直接作る
    @Override
    protected AABB makeBoundingBox() {
        return local == null ? super.makeBoundingBox() : local.move(position());
    }

    @Override
    public boolean isPickable() {
        return true;
    }

    // 操縦者の視線や弾が自分の機体に当たらないようにする
    @Override
    public Entity getRootVehicle() {
        return getParent().getRootVehicle();
    }

    @Override
    public boolean is(Entity entity) {
        return this == entity || getParent() == entity;
    }

    // TaCZ の貫通弾は getVehicle() との equals でしか自機を除外しないので、部位は機体と等しいことにする
    // shortcut: hashCode は部位ごとのまま。部位を機体と同じ Set や Map のキーに混ぜる時は見直す
    @Override
    public boolean equals(Object other) {
        return other == getParent() || super.equals(other);
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        return getParent().hurt(source, amount);
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        return getParent().interact(player, hand);
    }

    @Override
    public boolean shouldBeSaved() {
        return false;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
    }
}
