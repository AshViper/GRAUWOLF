package com.grauwolf.client;

import com.grauwolf.GrauwolfEntity;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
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

    private static final ResourceLocation RETICLE =
            ResourceLocation.fromNamespaceAndPath("grauwolf", "textures/gui/reticle.png");

    private final MultiBufferSource.BufferSource buffers;
    private final Vector3f eye;
    private final Vector3f forward;
    private final Vector3f right;
    private Vector3f up = new Vector3f(0, 1, 0);
    // 左右の表示の位置。画面の幅（視野角と縦横比）に合わせて外側へ寄せる
    private final float side = Mth.clamp(0.75F / RenderSystem.getProjectionMatrix().m00(), 0.9F, 1.55F);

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
        if (aim < 0.1F || GunSight.looking()) return; // 照準器があればそのレティクルを使う
        MonitorHud hud = new MonitorHud(buffers, eye, 0);
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        hud.forward.set(camera.getLookVector());
        hud.up = new Vector3f(camera.getUpVector());
        hud.right.set(camera.getLeftVector()).negate();
        hud.image(RETICLE, -0.13F, -0.13F, 0.26F, 0.26F, aim);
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
        text(tr("hud.grauwolf.frame"), -side, 0.19F, -1, DIM, alpha);
        text(Mth.ceil(mech.getHealth()) + " / " + Mth.ceil(mech.getMaxHealth()), -side, 0.14F, -1, healthColor, alpha);
        bar(-side, 0.07F, 0.34F, health, healthColor, alpha);
        double speed = Math.hypot(mech.getX() - mech.xo, mech.getZ() - mech.zo) * 20;
        String gait = !mech.onGround() ? "air" : mech.sneaking() ? "sneak" : speed > 5 ? "dash" : speed > 0.6 ? "walk" : "stop";
        text(String.format("%.1f m/s", speed), -side, 0.02F, -1, CYAN, alpha);
        text(tr("hud.grauwolf.gait." + gait), -side, -0.03F, -1, DIM, alpha);
        float fuel = mech.fuel();
        int fuelColor = fuel > 0.5F ? CYAN : fuel > 0.2F ? WARN : DANGER;
        text(tr("hud.grauwolf.fuel") + " " + Mth.ceil(fuel * 100) + "%", -side, -0.09F, -1, fuelColor, alpha);
        bar(-side, -0.16F, 0.34F, fuel, fuelColor, alpha);

        // 右: 腕
        boolean punching = mech.punching();
        text(tr("hud.grauwolf.melee"), side, 0.19F, 1, DIM, alpha);
        text(tr(punching ? "hud.grauwolf.striking" : "hud.grauwolf.ready"), side, 0.14F, 1,
                punching ? WARN : CYAN, alpha);
        weapon(mech, alpha);

        message(health, mech.bootTicks(partialTick), alpha);
    }

    // 右下: 装備した銃（TaCZ の銃 HUD と同じ内容）
    private void weapon(GrauwolfEntity mech, float alpha) {
        var gun = GrauwolfRenderer.gun(mech);
        if (gun.isEmpty()) return;
        weapon(gun, side, 1, alpha);
        // 二丁持ちの左手は左下に同じ内容を出す
        if (GrauwolfEntity.isGun(mech.getOffhandItem())) weapon(mech.getOffhandItem(), -side, -1, alpha);
    }

    private void weapon(ItemStack gun, float x, int align, float alpha) {
        var data = gun.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        int ammo = data.getInt("GunCurrentAmmoCount") + (data.getBoolean("HasBulletInBarrel") ? 1 : 0);
        var info = TaczState.info(gun);
        if (info != null) image(info.icon(), align > 0 ? x - 0.28F : x, -0.19F, 0.28F, 0.28F / 3, alpha);
        // 長い名前は照準の方へ伸びないように縮める
        String name = gun.getHoverName().getString();
        var font = Minecraft.getInstance().font;
        float room = (side - 0.3F) / TEXT;
        float fit = Mth.clamp(room / font.width(name), 0.75F, 1); // 読める大きさは保ち、残りは省く
        if (font.width(name) * fit > room) name = font.plainSubstrByWidth(name, (int) (room / fit) - font.width("…")) + "…";
        text(name, x, -0.21F, align, DIM, alpha, fit);
        String count = info == null ? String.valueOf(ammo) : ammo + " / " + info.capacity();
        text(count, x, -0.27F, align, ammo > 0 ? CYAN : DANGER, alpha, 1.6F);
        text(data.getString("GunFireMode"), x, -0.36F, align, DIM, alpha);
    }

    /** (x, y) を左下にしてテクスチャを貼る。 */
    private void image(ResourceLocation texture, float x, float y, float width, float height, float alpha) {
        VertexConsumer out = buffers.getBuffer(RenderType.text(texture));
        int color = (int) (alpha * 255) << 24 | 0xFFFFFF;
        float[][] corners = {{0, 0, 0, 1}, {1, 0, 1, 1}, {1, 1, 1, 0}, {0, 1, 0, 0}};
        for (float[] c : corners) {
            Vector3f p = point(x + c[0] * width, y + c[1] * height);
            out.addVertex(p.x, p.y, p.z).setColor(color).setUv(c[2], c[3]).setLight(LightTexture.FULL_BRIGHT);
        }
    }

    // 方位の下: 機体 AI のひとこと（字幕のみ）
    private void message(float health, float boot, float alpha) {
        String key = health <= 0.25F ? "critical" : health <= 0.5F ? "damaged" : boot < 110 ? "ready" : null;
        if (key == null) return;
        text(tr("voice.grauwolf." + key), 0, 0.37F, 0, health <= 0.25F ? DANGER : health <= 0.5F ? WARN : CYAN, alpha);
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
        text(text, x, y, align, rgb, alpha, 1);
    }

    private void text(String text, float x, float y, int align, int rgb, float alpha, float size) {
        float px = TEXT * size;
        if (alpha < 0.1F) return; // 透明度がほぼ 0 の文字は不透明扱いになる
        float s = px * DEPTH;
        Vector3f o = point(x, y);
        Matrix4f pose = new Matrix4f(
                right.x * s, right.y * s, right.z * s, 0,
                -up.x * s, -up.y * s, -up.z * s, 0,
                -forward.x * s, -forward.y * s, -forward.z * s, 0,
                o.x, o.y, o.z, 1);
        var font = Minecraft.getInstance().font;
        float left = align < 0 ? 0 : align > 0 ? -font.width(text) : -font.width(text) / 2F;
        // 背景は文字の奥に別の板で敷く（同じ面だと文字が欠ける）
        float w = font.width(text) * px;
        float x0 = x + left * px;
        quad(x0 - px * 2, y - px * 9, w + px * 4, px * 10, 0x020A0C, alpha * 0.75F, 1.02F);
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
