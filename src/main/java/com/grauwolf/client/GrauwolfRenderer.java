package com.grauwolf.client;

import com.grauwolf.Grauwolf;
import com.grauwolf.GrauwolfEntity;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.lwjgl.opengl.GL11;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.DefaultedEntityGeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;

import java.util.List;


/**
 * 操縦者の一人称では、ワールドを全部描いた後に深度を消してコックピットを重ねる。
 * 順番は モニター（深度だけ）→ 機体モデル（monitor キューブは除く）。モニターの奥は何も描かれず、外の景色が残る。
 * それ以外の場所にはモデルがそのまま見える。
 */
@EventBusSubscriber(modid = Grauwolf.MODID, value = Dist.CLIENT)
public class GrauwolfRenderer extends GeoEntityRenderer<GrauwolfEntity> {
    private static boolean drawingCockpit;
    private static boolean monitorPass;

    public GrauwolfRenderer(EntityRendererProvider.Context context) {
        super(context, new DefaultedEntityGeoModel<>(ResourceLocation.fromNamespaceAndPath(Grauwolf.MODID, "k7_grauwolf")));
    }

    private static boolean pilotView(GrauwolfEntity mech) {
        Minecraft mc = Minecraft.getInstance();
        return mc.options.getCameraType().isFirstPerson() && mc.player != null && mc.player.getVehicle() == mech;
    }

    @Override
    public void preRender(PoseStack poseStack, GrauwolfEntity mech, BakedGeoModel model, MultiBufferSource bufferSource,
                          VertexConsumer buffer, boolean isReRender, float partialTick, int light, int overlay, int colour) {
        super.preRender(poseStack, mech, model, bufferSource, buffer, isReRender, partialTick, light, overlay, colour);
        show(model.topLevelBones(), pilotView(mech));
    }

    private static void show(List<GeoBone> bones, boolean inside) {
        for (GeoBone bone : bones) {
            bone.setHidden(inside && bone.getName().endsWith("_monitor") != monitorPass);
            bone.setChildrenHidden(false);
            show(bone.getChildBones(), inside);
        }
    }

    @Override
    public void render(GrauwolfEntity mech, float entityYaw, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffers, int light) {
        if (pilotView(mech) && !drawingCockpit) return; // 通常の順番では描かない
        super.render(mech, entityYaw, partialTick, poseStack, buffers, light);
        if (mech.getControllingPassenger() == Minecraft.getInstance().player) followBody(mech);
    }

    // 直立時の目の位置（モデル px）と、胴体ボーンが静止姿勢から動いた分
    private static final Vector3f EYE = new Vector3f(0, 103, 8);

    /** 胴体（Body から根元まで）が今の姿勢で目の点を運んだ先（モデル px）。 */
    private static Vector3f eyeNow(GeoBone body) {
        var rest = body.getInitialSnapshot();
        Vector3f pivot = new Vector3f(body.getPivotX(), body.getPivotY(), body.getPivotZ());
        Vector3f point = new Vector3f(EYE).sub(pivot)
                .rotate(new Quaternionf().rotationZYX(rest.getRotZ(), rest.getRotY(), rest.getRotX()).invert())
                .add(pivot);
        for (GeoBone bone = body; bone != null; bone = bone.getParent()) {
            pivot.set(bone.getPivotX(), bone.getPivotY(), bone.getPivotZ());
            point.sub(pivot)
                    .rotate(new Quaternionf().rotationZYX(bone.getRotZ(), bone.getRotY(), bone.getRotX()))
                    .add(pivot)
                    .add(-bone.getPosX(), bone.getPosY(), bone.getPosZ());
        }
        return point;
    }

    /** 今の姿勢で目の位置がどれだけ動いたかを操縦者に伝える。外の景色が機体の揺れに乗る。 */
    private void followBody(GrauwolfEntity mech) {
        getGeoModel().getBone("Body").ifPresent(body -> {
            Vector3f moved = eyeNow(body).sub(EYE).mul(1.0875F / 16);
            mech.seatOffset = new Vec3(-moved.x, moved.y, -moved.z); // モデルは 180° 回して描かれる
        });
    }

    // アニメはこの直前に反映されるので、ここで打ち消すと遅れが出ない
    @Override
    public void renderRecursively(PoseStack poseStack, GrauwolfEntity mech, GeoBone bone, RenderType renderType,
                                  MultiBufferSource bufferSource, VertexConsumer buffer, boolean isReRender,
                                  float partialTick, int light, int overlay, int colour) {
        GeoBone body = drawingCockpit && bone.getParent() == null
                ? getGeoModel().getBone("Body").orElse(null) : null;
        poseStack.pushPose();
        if (body != null) {
            var rest = body.getInitialSnapshot();
            Quaternionf tilt = new Quaternionf().rotationZYX(body.getRotZ(), body.getRotY(), body.getRotX())
                    .mul(new Quaternionf().rotationZYX(rest.getRotZ(), rest.getRotY(), rest.getRotX()).invert());
            Vector3f point = eyeNow(body);
            poseStack.translate(EYE.x / 16, EYE.y / 16, EYE.z / 16);
            poseStack.mulPose(tilt.invert());
            poseStack.translate(-point.x / 16, -point.y / 16, -point.z / 16);
        }
        super.renderRecursively(poseStack, mech, bone, renderType, bufferSource, buffer, isReRender,
                partialTick, light, overlay, colour);
        poseStack.popPose();
    }
    @SubscribeEvent
    public static void cockpit(RenderLevelStageEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_WEATHER || mc.player == null
                || !(mc.player.getVehicle() instanceof GrauwolfEntity mech) || !pilotView(mech)) return;

        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        buffers.endBatch();
        RenderSystem.depthMask(true); // 天候の描画後は切れていることがあり、そのままだと消去も書き込みもできない
        RenderSystem.enableDepthTest();
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);

        PoseStack poseStack = new PoseStack();
        var camera = event.getCamera().getPosition();
        var eye = mc.player.getEyePosition(partialTick).subtract(camera);
        float yaw = Mth.rotLerp(partialTick, mech.yRotO, mech.getYRot());

        if (!(mc.getEntityRenderDispatcher().getRenderer(mech) instanceof GrauwolfRenderer renderer)) return;
        // 静止姿勢の目がカメラに重なる位置へ置く。胴体の動きは renderRecursively で打ち消すので、操縦席は視点から一切ずれない
        var eye2 = mc.player.getEyePosition(partialTick).subtract(camera);
        poseStack.translate(eye2.x, eye2.y, eye2.z);
        poseStack.mulPose(Axis.YP.rotationDegrees(-yaw));
        poseStack.translate(0, -EYE.y * 1.0875F / 16, EYE.z * 1.0875F / 16);
        poseStack.mulPose(Axis.YP.rotationDegrees(yaw));
        drawingCockpit = true;
        // 1 回目は monitor だけを深度に書く。内側から見るので裏面も描く
        monitorPass = true;
        RenderSystem.disableCull();
        renderer.render(mech, yaw, partialTick, poseStack,
                type -> buffers.getBuffer(RenderType.waterMask()), LightTexture.FULL_BRIGHT);
        buffers.endBatch();
        RenderSystem.enableCull();
        monitorPass = false;
        renderer.render(mech, yaw, partialTick, poseStack, buffers, LightTexture.FULL_BRIGHT);
        buffers.endBatch();
        drawingCockpit = false;
    }
}
