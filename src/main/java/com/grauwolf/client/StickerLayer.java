package com.grauwolf.client;

import com.grauwolf.Grauwolf;
import com.grauwolf.GrauwolfEntity;
import com.grauwolf.Stickers;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;

import java.util.Map;
import java.util.function.BooleanSupplier;

/** ステッカーを貼った板を、各スロットのボーンに少し浮かせて描く。光らない。 */
class StickerLayer extends GeoRenderLayer<GrauwolfEntity> {
    // center は描画座標（ピクセル。-x が機体の左、-z が前）、out は面の外向き、lean は上へ行くほど外へ出る傾き、size は長辺
    private record Spot(String bone, Vector3f center, Vector3f out, float lean, float size) {}

    private static final Map<String, Spot> SPOTS = Map.of(
            "chest", new Spot("hatch", new Vector3f(0, 100, -21), new Vector3f(0, 0, -1), 0, 13),
            "back", new Spot("bone20", new Vector3f(0, 97, 48.7F), new Vector3f(0, 0, 1), 0.64F, 13),
            "shoulder_left", new Spot("bone23", new Vector3f(-32, 91, 15), new Vector3f(-1, 0, 0), 0, 12),
            "shoulder_right", new Spot("bone21", new Vector3f(32, 91, 15), new Vector3f(1, 0, 0), 0, 12),
            "leg_left", new Spot("bone14", new Vector3f(-29.9F, 25, 21), new Vector3f(-1, 0, 0), 0, 10),
            "leg_right", new Spot("bone9", new Vector3f(29.9F, 25, 24), new Vector3f(1, 0, 0), 0, 10));

    private final BooleanSupplier visible;

    StickerLayer(GeoRenderer<GrauwolfEntity> renderer, BooleanSupplier visible) {
        super(renderer);
        this.visible = visible;
    }

    @Override
    public void renderForBone(PoseStack poseStack, GrauwolfEntity mech, GeoBone bone, RenderType renderType,
                              MultiBufferSource buffers, VertexConsumer buffer, float partialTick, int light, int overlay) {
        if (!visible.getAsBoolean() || bone.isHidden() || mech.deathTime > 4) return; // 焦げた残骸には残さない
        mech.stickers().forEach((slot, sticker) -> {
            Spot spot = SPOTS.get(slot);
            if (!spot.bone.equals(bone.getName())) return;
            float scale = spot.size / Math.max(sticker.width, sticker.height) / 2;
            Vector3f right = new Vector3f(spot.out.z, 0, -spot.out.x).mul(sticker.width * scale);
            Vector3f up = new Vector3f(spot.out).mul(spot.lean).add(0, 1, 0).normalize().mul(sticker.height * scale);
            Vector3f normal = new Vector3f(spot.out).sub(0, spot.lean, 0).normalize();
            VertexConsumer quad = buffers.getBuffer(RenderType.entityCutoutNoCull(ResourceLocation.fromNamespaceAndPath(
                    Grauwolf.MODID, "textures/entity/sticker/" + sticker.id() + ".png")));
            float[][] corners = {{-1, 1, 0, 0}, {-1, -1, 0, 1}, {1, -1, 1, 1}, {1, 1, 1, 0}}; // 右, 上, u, v
            for (float[] c : corners) {
                Vector3f p = new Vector3f(spot.center).add(new Vector3f(right).mul(c[0])).add(new Vector3f(up).mul(c[1])).div(16);
                quad.addVertex(poseStack.last(), p.x, p.y, p.z).setColor(-1).setUv(c[2], c[3]).setOverlay(overlay)
                        .setLight(light).setNormal(poseStack.last(), normal.x, normal.y, normal.z);
            }
            buffers.getBuffer(renderType); // 機体の続きを描くバッファに戻す
        });
    }
}
