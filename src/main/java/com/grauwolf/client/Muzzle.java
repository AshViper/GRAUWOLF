package com.grauwolf.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** 描いた銃の銃口の位置（機体の位置からの相対）。銃ごとのモデルから取るので、銃が変わっても合う。 */
public final class Muzzle {
    static boolean drawing; // 自分の機体の銃を描いている間だけ true
    static boolean left;    // 描いているのは左手の銃
    static Vec3 offset;
    static Vec3 leftOffset;
    static Vec3 eye; // 同じ瞬間の操縦者の目。サーバーの目はしゃがみで下がらないので一緒に送る

    /** TaCZ は「今描いている銃の持ち主」が無いと銃口を計算しないので、描く間だけ機体を入れる。 */
    static void holder(LivingEntity entity) {
        try {
            var field = Class.forName("com.tacz.guns.client.particle.ThirdPersonMuzzleParticleManager")
                    .getDeclaredField("currentEntity");
            field.setAccessible(true);
            field.set(null, entity);
        } catch (ClassNotFoundException e) {
            // TaCZ が無い
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("TaCZ の銃の持ち主を設定できません", e);
        }
    }

    public static void capture(Matrix4f pose) {
        if (!drawing) return;
        Vector3f point = pose.getTranslation(new Vector3f()); // カメラからの相対
        Minecraft mc = Minecraft.getInstance();
        float partialTick = mc.getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 base = mc.player.getVehicle().getPosition(partialTick);
        Vec3 at = mc.gameRenderer.getMainCamera().getPosition().add(point.x, point.y, point.z).subtract(base);
        if (left) leftOffset = at;
        else offset = at;
        eye = mc.player.getEyePosition(partialTick).subtract(base);
    }
}
