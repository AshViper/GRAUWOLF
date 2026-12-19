package com.grauwolf.client;

import com.grauwolf.GrauwolfEntity;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * モニターに出す操縦 UI。機体の正面に固定した仮想の画面に描くので、見回しても機体側に残る。
 * 座標は「正面の距離 1 に対する位置」（x は右が +、y は上が +）。
 */
final class MonitorHud {
    private static final float DEPTH = 0.2F;      // 側面のモニターより手前に置く（奥だと隠れる）
    private static final float TEXT = 0.0048F;    // 文字 1px の大きさ
    private static final int CYAN = 0x35E0E0, DIM = 0x8FE8E8, WARN = 0xFFB040, DANGER = 0xFF5040;

    private final MultiBufferSource.BufferSource buffers;
    private final Vector3f eye;
    private final Vector3f forward;
    private final Vector3f right;
    private Vector3f up = new Vector3f(0, 1, 0);

    private MonitorHud(MultiBufferSource.BufferSource buffers, Vec3 eye, float yaw) {
        this.buffers = buffers;
        this.eye = eye.toVector3f();
        forward = Vec3.directionFromRotation(0, yaw).toVector3f();
        right = new Vector3f(forward).cross(up);
    }

    static void draw(MultiBufferSource.BufferSource buffers, GrauwolfEntity mech, Vec3 eye, float yaw, float partialTick) {
        MonitorHud hud = new MonitorHud(buffers, eye, yaw);
        float boot = mech.bootTicks(partialTick);
        if (boot < 21) hud.boot(boot);
        else if (boot >= 34) hud.status(mech, yaw, partialTick, Math.min(1, (boot - 34) / 10));
        buffers.endBatch();
        if (boot >= 34) sight(buffers, mech, eye);
    }

    /** 銃の照準中は視線の中心にサイトを出す。計器と違って機体ではなく視線に付く。 */
    private static void sight(MultiBufferSource.BufferSource buffers, GrauwolfEntity mech, Vec3 eye) {
        if (GrauwolfRenderer.gun(mech).isEmpty()) return;
        float aim = TaczState.aiming(mech);
        if (aim < 0.1F) return;
        MonitorHud hud = new MonitorHud(buffers, eye, 0);
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        hud.forward.set(camera.getLookVector());
        hud.up = new Vector3f(camera.getUpVector());
        hud.right.set(camera.getLeftVector()).negate();
        hud.quad(-0.004F, -0.004F, 0.008F, 0.008F, DANGER, aim);
        for (int side : new int[] {-1, 1}) {
            hud.quad(side * 0.06F - 0.025F, -0.002F, 0.05F, 0.004F, CYAN, aim);
            hud.quad(-0.002F, side * 0.06F - 0.025F, 0.004F, 0.05F, CYAN, aim);
        }
        for (int i = 0; i < 48; i++) {
            float a = i * Mth.TWO_PI / 48;
            hud.quad(Mth.cos(a) * 0.11F - 0.003F, Mth.sin(a) * 0.11F - 0.003F, 0.006F, 0.006F, CYAN, aim);
        }
        buffers.endBatch();
    }

    private void boot(float t) {
        text(tr("boot.grauwolf.title"), 0, 0.14F, 0, CYAN, 1);
        text(tr(t < 9 ? "boot.grauwolf.check" : "boot.grauwolf.link"), 0, 0.09F, 0, DIM, 1);
        bar(-0.25F, 0.02F, 0.5F, Mth.clamp(t / 18, 0, 1), CYAN, 1);
    }

    private void status(GrauwolfEntity mech, float yaw, float partialTick, float alpha) {
        // 上: 方位
        String[] points = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
        float heading = Mth.positiveModulo(yaw, 360);
        for (int i = -2; i <= 2; i++) {
            int step = Math.round(heading / 45) + i;
            float offset = (step * 45 - heading) / 45 * 0.16F;
            text(points[Math.floorMod(step, 8)], offset, 0.46F, 0, i == 0 ? CYAN : DIM, alpha);
        }
        quad(-0.003F, 0.405F, 0.006F, 0.02F, CYAN, alpha);

        // 左: 機体耐久と走り方
        float health = mech.getHealth() / mech.getMaxHealth();
        int healthColor = health > 0.5F ? CYAN : health > 0.25F ? WARN : DANGER;
        text(tr("hud.grauwolf.frame"), -0.85F, 0.19F, -1, DIM, alpha);
        text(Mth.ceil(mech.getHealth()) + " / " + Mth.ceil(mech.getMaxHealth()), -0.85F, 0.14F, -1, healthColor, alpha);
        bar(-0.85F, 0.07F, 0.34F, health, healthColor, alpha);
        double speed = Math.hypot(mech.getX() - mech.xo, mech.getZ() - mech.zo) * 20;
        String gait = !mech.onGround() ? "air" : mech.sneaking() ? "sneak" : speed > 5 ? "dash" : speed > 0.6 ? "walk" : "stop";
        text(String.format("%.1f m/s", speed), -0.85F, 0.02F, -1, CYAN, alpha);
        text(tr("hud.grauwolf.gait." + gait), -0.85F, -0.03F, -1, DIM, alpha);

        // 右: 腕
        boolean punching = mech.punching();
        text(tr("hud.grauwolf.melee"), 0.85F, 0.19F, 1, DIM, alpha);
        text(tr(punching ? "hud.grauwolf.striking" : "hud.grauwolf.ready"), 0.85F, 0.14F, 1,
                punching ? WARN : CYAN, alpha);
        var gun = GrauwolfRenderer.gun(mech);
        if (!gun.isEmpty()) {
            var data = gun.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
            int ammo = data.getInt("GunCurrentAmmoCount") + (data.getBoolean("HasBulletInBarrel") ? 1 : 0);
            text("AMMO " + ammo, 0.85F, 0.07F, 1, ammo > 0 ? CYAN : DANGER, alpha);
        }

        target(mech, partialTick, alpha);
        message(health, mech.bootTicks(partialTick), alpha);
    }

    // 方位の下: 機体 AI のひとこと（字幕のみ）
    private void message(float health, float boot, float alpha) {
        String key = health <= 0.25F ? "critical" : health <= 0.5F ? "damaged" : boot < 110 ? "ready" : null;
        if (key == null) return;
        text(tr("voice.grauwolf." + key), 0, 0.37F, 0, health <= 0.25F ? DANGER : health <= 0.5F ? WARN : CYAN, alpha);
    }

    // 下寄り中央: 視線の先の生き物
    private void target(GrauwolfEntity mech, float partialTick, float alpha) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Vec3 from = mc.player.getEyePosition(partialTick);
        Vec3 look = mc.player.getViewVector(partialTick);
        Vec3 to = from.add(look.scale(64));
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(mech.level(), mc.player, from, to,
                mc.player.getBoundingBox().expandTowards(look.scale(64)).inflate(1),
                e -> e instanceof LivingEntity && e != mech && e != mc.player && e.isAlive());
        if (hit == null || !(hit.getEntity() instanceof LivingEntity target)) return;
        double distance = from.distanceTo(target.position());
        text(target.getDisplayName().getString(), 0, -0.14F, 0, WARN, alpha);
        text(String.format("%.0f m   HP %d", distance, Mth.ceil(target.getHealth())), 0, -0.19F, 0, CYAN, alpha);
        // 照準を挟む括弧（格闘が届く距離なら色を変える）
        int color = distance <= 7 ? DANGER : CYAN;
        for (int side : new int[] {-1, 1}) {
            quad(side * 0.075F - 0.004F, -0.06F, 0.008F, 0.12F, color, alpha);
            for (float y : new float[] {-0.06F, 0.052F}) {
                quad(side < 0 ? -0.075F : 0.045F, y, 0.03F, 0.008F, color, alpha);
            }
        }
    }

    private static String tr(String key) {
        return Component.translatable(key).getString();
    }

    private Vector3f point(float x, float y) {
        return new Vector3f(forward)
                .add(new Vector3f(right).mul(x))
                .add(new Vector3f(up).mul(y))
                .mul(DEPTH)
                .add(eye);
    }

    /** align: -1 左ぞろえ、0 中央、1 右ぞろえ。 */
    private void text(String text, float x, float y, int align, int rgb, float alpha) {
        if (alpha < 0.1F) return; // 透明度がほぼ 0 の文字は不透明扱いになる
        float s = TEXT * DEPTH;
        Vector3f o = point(x, y);
        Matrix4f pose = new Matrix4f(
                right.x * s, right.y * s, right.z * s, 0,
                -up.x * s, -up.y * s, -up.z * s, 0,
                -forward.x * s, -forward.y * s, -forward.z * s, 0,
                o.x, o.y, o.z, 1);
        var font = Minecraft.getInstance().font;
        float left = align < 0 ? 0 : align > 0 ? -font.width(text) : -font.width(text) / 2F;
        // 背景は文字の奥に別の板で敷く（同じ面だと文字が欠ける）
        float w = font.width(text) * TEXT;
        float x0 = x + left * TEXT;
        quad(x0 - TEXT * 2, y - TEXT * 9, w + TEXT * 4, TEXT * 10, 0x020A0C, alpha * 0.75F, 1.02F);
        font.drawInBatch(text, left, 0, (int) (alpha * 255) << 24 | rgb, false, pose, buffers,
                Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
    }

    private void bar(float x, float y, float width, float value, int rgb, float alpha) {
        quad(x, y, width, 0.012F, 0x12403F, alpha, 1.02F);
        quad(x, y, width * Mth.clamp(value, 0, 1), 0.012F, rgb, alpha);
    }

    private void quad(float x, float y, float width, float height, int rgb, float alpha) {
        quad(x, y, width, height, rgb, alpha, 1);
    }

    /** push: 視点からの距離の倍率（1 より大きいと文字の奥になる）。 */
    private void quad(float x, float y, float width, float height, int rgb, float alpha, float push) {
        VertexConsumer out = buffers.getBuffer(RenderType.debugQuads());
        int color = (int) (alpha * 255) << 24 | rgb;
        for (Vector3f p : new Vector3f[] {point(x, y), point(x + width, y), point(x + width, y + height), point(x, y + height)}) {
            Vector3f q = p.sub(eye, new Vector3f()).mul(push).add(eye);
            out.addVertex(q.x, q.y, q.z).setColor(color);
        }
    }
}
