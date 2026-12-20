package com.grauwolf.client;

import com.grauwolf.GrauwolfEntity;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * コックピットの画面（MFD）とボタン・レバー。画面の横のボタンで表示ページを切り替え、
 * モニターページにするとその画面は外が映る窓になる。レバーは左から 電源・輝度・レーダー距離・レーダー対象。
 */
final class Cockpit {
    private enum Page { FRAME, WEAPON, NAV, RADAR, MONITOR, ENV }

    private static final float SCALE = 1.0875F / 16;  // モデル px → ブロック（狙いの枠の大きさ用）
    private static final float UNIT = 3F / 64;        // 画面の描画単位（モデル px）。3px 四方の画面が 64x64
    private static final int CYAN = 0x35E0E0, DIM = 0x8FE8E8, WARN = 0xFFB040, DANGER = 0xFF5040;

    // 正面上, 左, 右, 中央, 下
    private static final Page[] pages = {Page.FRAME, Page.WEAPON, Page.RADAR, Page.NAV, Page.ENV};
    private static final boolean[] levers = {true, true, false, false}; // 電源, 明るい, 64m, 全生物
    /** 視線が向いているボタン・レバー（ボタンの後ろにレバーが続く番号）。無ければ -1。 */
    static int target = -1;
    /** 描画中の cockpit ボーンの行列（モデルのブロック座標 → カメラ相対）。 */
    static final Matrix4f pose = new Matrix4f();

    private final MultiBufferSource.BufferSource buffers;
    private final float yaw;
    // 描画中の画面
    private Vector3f center, up, normal;

    private Cockpit(MultiBufferSource.BufferSource buffers, float yaw) {
        this.buffers = buffers;
        this.yaw = yaw;
    }

    /** この名前のボーンが今は外を映す窓かどうか。 */
    static boolean window(String bone) {
        return bone.startsWith("display") && levers[0] && pages[bone.charAt(7) - '0'] == Page.MONITOR;
    }

    static float leverAngle(int lever) {
        return levers[lever] ? 0.6F : -0.6F;
    }

    static void press() {
        int buttons = CockpitLayout.BUTTONS.length;
        if (target < 0) return;
        if (target < buttons) {
            float[] b = CockpitLayout.BUTTONS[target];
            if ((int) b[4] < Page.values().length) pages[(int) b[3]] = Page.values()[(int) b[4]];
        } else {
            levers[target - buttons] ^= true;
        }
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.6F));
    }

    /** 狙っているボタン・レバーの説明。 */
    static Component caption() {
        int buttons = CockpitLayout.BUTTONS.length;
        if (target >= buttons) {
            int lever = target - buttons;
            return Component.translatable("mfd.grauwolf.lever" + lever + (levers[lever] ? ".on" : ".off"));
        }
        float[] b = CockpitLayout.BUTTONS[target];
        int page = (int) b[4];
        return Component.translatable("mfd.grauwolf.display" + (int) b[3]).append(": ")
                .append(Component.translatable("mfd.grauwolf.page."
                        + (page < Page.values().length ? Page.values()[page].name().toLowerCase() : "none")));
    }

    static void draw(MultiBufferSource.BufferSource buffers, GrauwolfEntity mech, Vec3 eye, float yaw,
                     float partialTick, Camera camera) {
        Cockpit c = new Cockpit(buffers, yaw);
        c.aim(eye, camera);
        boolean on = levers[0] && mech.bootTicks(partialTick) >= 34;
        for (int i = 0; i < pages.length; i++) {
            if (levers[0] && pages[i] == Page.MONITOR) continue; // 窓には何も重ねない
            c.screen(i, mech, on);
        }
        buffers.endBatch();
    }

    /** モデル px の点をカメラ相対の位置にする。 */
    private Vector3f world(Vector3f p) {
        return pose.transformPosition(new Vector3f(p).div(16));
    }

    // 視線に一番近いボタン・レバーを選び、枠を付ける
    private void aim(Vec3 eye, Camera camera) {
        Vector3f look = camera.getLookVector();
        int buttons = CockpitLayout.BUTTONS.length;
        float best = Float.MAX_VALUE;
        Vector3f found = null;
        target = -1;
        for (int i = 0; i < buttons + CockpitLayout.LEVERS.length; i++) {
            float[] p = i < buttons ? CockpitLayout.BUTTONS[i] : CockpitLayout.LEVERS[i - buttons];
            Vector3f at = world(new Vector3f(p[0], p[1], p[2]));
            float angle = look.angle(at.sub(eye.toVector3f(), new Vector3f()));
            if (angle < (i < buttons ? 3 : 5) * Mth.DEG_TO_RAD && angle < best) {
                best = angle;
                target = i;
                found = at;
            }
        }
        if (found == null) return;
        // 少し手前に寄せて、ボタンに埋まらないようにする
        Vector3f at = found.lerp(eye.toVector3f(), 0.05F);
        Vector3f right = new Vector3f(camera.getLeftVector()).negate(), top = new Vector3f(camera.getUpVector());
        float r = 0.4F * SCALE, t = 0.08F * SCALE;
        line(at, right, top, -r, -r, 2 * r, t);
        line(at, right, top, -r, r - t, 2 * r, t);
        line(at, right, top, -r, -r, t, 2 * r);
        line(at, right, top, r - t, -r, t, 2 * r);
        buffers.endBatch();
    }

    private void line(Vector3f at, Vector3f right, Vector3f top, float x, float y, float w, float h) {
        VertexConsumer out = buffers.getBuffer(RenderType.debugQuads());
        for (float[] c : new float[][] {{x, y}, {x + w, y}, {x + w, y + h}, {x, y + h}}) {
            Vector3f p = new Vector3f(at).add(new Vector3f(right).mul(c[0])).add(new Vector3f(top).mul(c[1]));
            out.addVertex(p.x, p.y, p.z).setColor(0xFFFFE060);
        }
    }

    private void screen(int index, GrauwolfEntity mech, boolean on) {
        float[] d = CockpitLayout.DISPLAYS[index];
        center = new Vector3f(d[0], d[1], d[2]);
        up = new Vector3f(0, d[5], d[6]);
        normal = new Vector3f(1, 0, 0).cross(up);
        float w = d[3] / UNIT, h = d[4] / UNIT;
        rect(-w / 2, -h / 2, w, h, on ? 0x06181C : 0x020405, 1);
        if (!on) return;
        float top = h / 2 - 2;
        text(tr("mfd.grauwolf.page." + pages[index].name().toLowerCase()), 0, top, 0, DIM);
        rect(-w / 2 + 3, top - 10, w - 6, 1, CYAN, 2);
        float left = -w / 2 + 4, y = top - 13;
        switch (pages[index]) {
            case FRAME -> {
                float health = mech.getHealth() / mech.getMaxHealth();
                int color = health > 0.5F ? CYAN : health > 0.25F ? WARN : DANGER;
                text(Mth.ceil(mech.getHealth()) + "/" + Mth.ceil(mech.getMaxHealth()), left, y, -1, color);
                rect(left, y - 14, w - 8, 3, 0x12403F, 2);
                rect(left, y - 14, (w - 8) * Mth.clamp(health, 0, 1), 3, color, 3);
                text(Mth.ceil(health * 100) + "%", left, y - 19, -1, color);
                text(tr("hud.grauwolf.fuel") + " " + Mth.ceil(mech.fuel() * 100) + "%", left + w - 8, y - 19, 1, mech.fuel() > 0.2F ? CYAN : DANGER);
            }
            case WEAPON -> {
                var gun = GrauwolfRenderer.gun(mech);
                if (gun.isEmpty()) {
                    text(tr("mfd.grauwolf.fist"), left, y, -1, CYAN);
                    text(tr(mech.punching() ? "hud.grauwolf.striking" : "hud.grauwolf.ready"), left, y - 11, -1,
                            mech.punching() ? WARN : DIM);
                } else {
                    var data = gun.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
                    int ammo = data.getInt("GunCurrentAmmoCount") + (data.getBoolean("HasBulletInBarrel") ? 1 : 0);
                    var info = TaczState.info(gun);
                    text(Minecraft.getInstance().font.plainSubstrByWidth(gun.getHoverName().getString(), (int) w - 8),
                            left, y, -1, DIM);
                    text(info == null ? String.valueOf(ammo) : ammo + "/" + info.capacity(), left, y - 11, -1,
                            ammo > 0 ? CYAN : DANGER);
                    text(data.getString("GunFireMode"), left, y - 22, -1, DIM);
                    var other = mech.getOffhandItem();
                    if (GrauwolfEntity.isGun(other)) {
                        var tag = other.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
                        int count = tag.getInt("GunCurrentAmmoCount") + (tag.getBoolean("HasBulletInBarrel") ? 1 : 0);
                        var otherInfo = TaczState.info(other);
                        text("L " + (otherInfo == null ? String.valueOf(count) : count + "/" + otherInfo.capacity()), left, y - 33, -1,
                                count > 0 ? CYAN : DANGER);
                    }
                }
            }
            case NAV -> {
                double speed = Math.hypot(mech.getX() - mech.xo, mech.getZ() - mech.zo) * 20;
                text("HDG " + Math.round(Mth.positiveModulo(yaw + 180, 360)), left, y, -1, CYAN);
                text("X " + mech.getBlockX(), left, y - 10, -1, DIM);
                text("Y " + mech.getBlockY(), left, y - 20, -1, DIM);
                text("Z " + mech.getBlockZ(), left, y - 30, -1, DIM);
                text(String.format("%.1f m/s", speed), left, y - 40, -1, CYAN);
            }
            case RADAR -> radar(mech, h);
            case ENV -> {
                var level = mech.level();
                long time = (level.getDayTime() + 6000) % 24000;
                text(String.format("%02d:%02d", time / 1000, time % 1000 * 60 / 1000), left, y, -1, CYAN);
                text(tr("mfd.grauwolf.weather." + (level.isThundering() ? "thunder" : level.isRaining() ? "rain" : "clear")),
                        left, y - 11, -1, DIM);
                text(tr("mfd.grauwolf.light") + " " + level.getMaxLocalRawBrightness(mech.blockPosition().above()),
                        left, y - 22, -1, DIM);
                level.getBiome(mech.blockPosition()).unwrapKey().ifPresent(key -> text(
                        Minecraft.getInstance().font.plainSubstrByWidth(
                                tr(Util.makeDescriptionId("biome", key.location())), (int) w - 8), left, y - 33, -1, DIM));
            }
            case MONITOR -> { }
        }
    }

    // 上が機体の正面
    private void radar(GrauwolfEntity mech, float h) {
        int range = levers[2] ? 64 : 32;
        float r = h / 2 - 9, cy = -6;
        rect(-r, cy, 2 * r, 1, 0x12403F, 2);
        rect(-0.5F, cy - r, 1, 2 * r, 0x12403F, 2);
        rect(-1.5F, cy - 1.5F, 3, 3, CYAN, 3);
        Vec3 forward = Vec3.directionFromRotation(0, yaw);
        for (var e : mech.level().getEntitiesOfClass(LivingEntity.class, mech.getBoundingBox().inflate(range),
                e -> e != mech && e != mech.getControllingPassenger() && (levers[3] || e instanceof Enemy))) {
            Vec3 to = e.position().subtract(mech.position());
            float x = (float) (to.z * -forward.x + to.x * forward.z) * -r / range;
            float y = (float) (to.x * forward.x + to.z * forward.z) * r / range;
            if (Math.abs(x) <= r && Math.abs(y) <= r) rect(x - 1, cy + y - 1, 2, 2, e instanceof Enemy ? DANGER : DIM, 3);
        }
        text(range + "m", r + 9, cy - r + 9, 1, DIM);
    }

    private static String tr(String key) {
        return Component.translatable(key).getString();
    }

    /** 画面上の点（中心が原点、UNIT 単位）。layer が大きいほど手前。 */
    private Vector3f point(float x, float y, int layer) {
        return world(new Vector3f(center)
                .add(x * UNIT, 0, 0)
                .add(new Vector3f(up).mul(y * UNIT))
                .add(new Vector3f(normal).mul(0.03F * layer)));
    }

    private static int shade(int rgb) {
        if (levers[1]) return rgb;
        return (rgb >> 1) & 0x7F7F7F;
    }

    private void rect(float x, float y, float w, float h, int rgb, int layer) {
        VertexConsumer out = buffers.getBuffer(RenderType.debugQuads());
        int color = 0xFF000000 | shade(rgb);
        for (Vector3f p : new Vector3f[] {point(x, y, layer), point(x + w, y, layer),
                point(x + w, y + h, layer), point(x, y + h, layer)}) {
            out.addVertex(p.x, p.y, p.z).setColor(color);
        }
    }

    /** y は文字の上端。align: -1 左ぞろえ、0 中央、1 右ぞろえ。 */
    private void text(String text, float x, float y, int align, int rgb) {
        var font = Minecraft.getInstance().font;
        Vector3f o = point(x, y, 3);
        Vector3f right = point(x + 1, y, 3).sub(o);
        Vector3f down = point(x, y - 1, 3).sub(o);
        Vector3f out = new Vector3f(down).cross(right).normalize().mul(right.length());
        Matrix4f pose = new Matrix4f(
                right.x, right.y, right.z, 0,
                down.x, down.y, down.z, 0,
                out.x, out.y, out.z, 0,
                o.x, o.y, o.z, 1);
        float from = align < 0 ? 0 : align > 0 ? -font.width(text) : -font.width(text) / 2F;
        font.drawInBatch(text, from, 0, 0xFF000000 | shade(rgb), false, pose, buffers,
                Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
    }
}
