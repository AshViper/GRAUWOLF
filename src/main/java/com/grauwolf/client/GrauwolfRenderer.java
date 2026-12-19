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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import software.bernie.geckolib.renderer.layer.BlockAndItemGeoLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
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
import java.util.Map;


/**
 * 操縦者の一人称では、ワールドを全部描いた後に深度を消してコックピットを重ねる。
 * 順番は モニター（深度だけ）→ 機体モデル（monitor キューブは除く）。モニターの奥は何も描かれず、外の景色が残る。
 * それ以外の場所にはモデルがそのまま見える。
 */
@EventBusSubscriber(modid = Grauwolf.MODID, value = Dist.CLIENT)
public class GrauwolfRenderer extends GeoEntityRenderer<GrauwolfEntity> {
    private static boolean drawingCockpit;
    private static boolean monitorPass;
    private static boolean armPass;
    private static boolean forearmsOnly; // 銃を構えた上腕は目の前を塞ぐので、コックピットには前腕から先だけ映す

    public GrauwolfRenderer(EntityRendererProvider.Context context) {
        super(context, new DefaultedEntityGeoModel<>(ResourceLocation.fromNamespaceAndPath(Grauwolf.MODID, "k7_grauwolf")));
        addRenderLayer(new BlockAndItemGeoLayer<>(this) {
            @Override
            protected ItemStack getStackForBone(GeoBone bone, GrauwolfEntity mech) {
                if (monitorPass || !bone.getName().equals("hand")) return null;
                ItemStack gun = mech.getMainHandItem();
                return GrauwolfEntity.isGun(gun) ? gun : null;
            }

            @Override
            protected ItemDisplayContext getTransformTypeForStack(GeoBone bone, ItemStack stack, GrauwolfEntity mech) {
                return ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
            }

            @Override
            protected void renderStackForBone(PoseStack poseStack, GeoBone bone, ItemStack stack, GrauwolfEntity mech,
                                              MultiBufferSource buffers, float partialTick, int light, int overlay) {
                poseStack.translate(0, -GUN_GRIP / 16, 0);
                // 腕がどんな角度でも銃口は照準の上下どおり正面を向ける（手の回転を打ち消す）
                GeoBone lower = bone.getParent();
                if (!gun(mech).isEmpty()) poseStack.mulPose(rotation(lower.getParent()).mul(rotation(lower)).invert()
                        .rotateX(-pitch(mech, partialTick)));
                // 弾倉を替える間は銃口を少し上げて横に傾ける
                poseStack.mulPose(Axis.XP.rotationDegrees(18 * mech.reloadTilt));
                poseStack.mulPose(Axis.ZP.rotationDegrees(25 * mech.reloadTilt));
                if (TaczState.hipFired(stack)) poseStack.mulPose(Axis.XP.rotationDegrees(-90));
                poseStack.translate(0, 4F / 16, -6F / 16); // TaCZ の表示位置のずれを戻して、握りを右手に合わせる
                poseStack.scale(GUN_SCALE, GUN_SCALE, GUN_SCALE);
                super.renderStackForBone(poseStack, bone, stack, mech, buffers, partialTick, light, overlay);
            }
        });
    }

    private static final float GUN_SCALE = 3.5F; // 人の手の銃を機体の大きさに合わせる
    private static final float GUN_GRIP = 4;     // 手首から握りまで（モデル px）

    /** 操縦中の機体が構える TaCZ の銃。無ければ空。 */
    static ItemStack gun(GrauwolfEntity mech) {
        if (!(mech.getControllingPassenger() instanceof Player) || mech.boarding()) return ItemStack.EMPTY;
        ItemStack stack = mech.getMainHandItem();
        return GrauwolfEntity.isGun(stack) ? stack : ItemStack.EMPTY;
    }

    // 銃はロボットが持つので、本人の手と体は描かない（TaCZ の一人称描画より先に止める）
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hideHand(RenderHandEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getVehicle() instanceof GrauwolfEntity mech && !gun(mech).isEmpty()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void hidePilot(RenderPlayerEvent.Pre event) {
        if (event.getEntity().getVehicle() instanceof GrauwolfEntity mech && !gun(mech).isEmpty()) {
            event.setCanceled(true);
        }
    }

    // 両手で構える姿勢（度）。右手は胸の右で握り、左手は前方の被筒に届くよう逆運動学で求めた値
    private static final Map<String, Vector3f> AIM = Map.of(
            "Rarm", new Vector3f(-15.4F, 48.3F, 1.2F), "Lower arm", new Vector3f(124.3F, 0, 0), "hand", new Vector3f(),
            "Larm", new Vector3f(65.6F, -47.4F, -11), "Lower_arm2", new Vector3f(33.4F, 0, 0), "hand3", new Vector3f());

    private static final float WAIST_Z = 13.075F; // Body の軸

    private static boolean upperBody(GeoBone bone) {
        String name = bone.getName();
        return name.equals("Body") || name.equals("Rarm") || name.equals("Larm");
    }

    /** 銃を持つ間の上半身のひねり（度、右が正）。機体の向きから視線まで。 */
    private static float twist(GrauwolfEntity mech, float partialTick) {
        if (gun(mech).isEmpty()) return 0;
        float body = Mth.rotLerp(partialTick, mech.yBodyRotO, mech.yBodyRot);
        float view = mech.getControllingPassenger().getViewYRot(partialTick);
        return Mth.clamp(Mth.wrapDegrees(view - body), -70, 70);
    }

    private static Quaternionf rotation(GeoBone bone) {
        return new Quaternionf().rotationZYX(bone.getRotZ(), bone.getRotY(), bone.getRotX());
    }

    private static float pitch(GrauwolfEntity mech, float partialTick) {
        return Mth.clamp(mech.getControllingPassenger().getViewXRot(partialTick), -50, 35) * Mth.DEG_TO_RAD;
    }

    /** 銃を持つ間は両腕を構えの姿勢にする。肩から上下に回すので両手の位置関係は変わらない。 */
    private void aim(GrauwolfEntity mech, GeoBone bone, float partialTick) {
        Vector3f pose = AIM.get(bone.getName());
        if (pose == null || gun(mech).isEmpty()) return;
        Quaternionf q = new Quaternionf().rotationZYX(pose.z * Mth.DEG_TO_RAD, pose.y * Mth.DEG_TO_RAD, pose.x * Mth.DEG_TO_RAD);
        if (bone.getName().equals("Rarm") || bone.getName().equals("Larm")) {
            q.premul(new Quaternionf().rotationX(-pitch(mech, partialTick)));
        }
        float down = bone.getName().equals("Larm") ? mech.reloadDown : 0;
        if (down != 0) q.premul(new Quaternionf().rotationX(-40 * down * Mth.DEG_TO_RAD));
        if (bone.getName().equals("Lower_arm2")) q.rotateX(-35 * mech.reloadDown * Mth.DEG_TO_RAD);
        Vector3f angles = new Matrix3f().set(q).getEulerAnglesZYX(new Vector3f()); // Quaternionf 版は大きい角度でずれる
        bone.setRotX(angles.x);
        bone.setRotY(angles.y);
        bone.setRotZ(angles.z);
        bone.setPosX(0);
        bone.setPosY(0);
        // 左手を前の被筒まで届かせるため、肩は前へ 10px せり出す
        bone.setPosZ(bone.getName().equals("Rarm") || bone.getName().equals("Larm") ? -10 : 0);
    }

    /** TaCZ のリロードの進みから、左手の下げ具合と銃の傾きを決める。 */
    private static void updateReload(GrauwolfEntity mech, float partialTick) {
        TaczState.Reload reload = gun(mech).isEmpty() ? null
                : TaczState.reload(mech);
        if (reload == null) {
            mech.reloadPhase = "";
            mech.reloadDown = mech.reloadTilt = 0;
            return;
        }
        // 段階の長さは同期されないので、段階に入って最初に見た残り時間を全体とする
        if (!reload.phase().equals(mech.reloadPhase) || reload.left() > mech.reloadTotal) {
            mech.reloadPhase = reload.phase();
            mech.reloadTotal = Math.max(1, reload.left());
        }
        float t = Mth.clamp(1 - (reload.left() - partialTick * 50) / mech.reloadTotal, 0, 1);
        if (reload.phase().endsWith("FEEDING")) {
            // 弾倉へ手を伸ばし、下げて交換し、戻して挿す
            mech.reloadDown = Mth.sin(t * Mth.PI) * 0.75F + Math.min(1, t * 4) * Math.min(1, (1 - t) * 4) * 0.25F;
            mech.reloadTilt = Math.min(1, t * 4);
        } else {
            // 撃ち切りの時は槓桿を引くぶん、もう一度小さく手が動く
            mech.reloadDown = reload.phase().startsWith("EMPTY") ? Mth.sin(t * Mth.PI) * 0.3F : 0;
            mech.reloadTilt = 1 - t;
        }
    }

    private static boolean pilotView(GrauwolfEntity mech) {
        Minecraft mc = Minecraft.getInstance();
        return mc.options.getCameraType().isFirstPerson() && mc.player != null && mc.player.getVehicle() == mech && !mech.boarding(); // 乗り込み中は外の機体をそのまま見せる
    }

    @Override
    public void preRender(PoseStack poseStack, GrauwolfEntity mech, BakedGeoModel model, MultiBufferSource bufferSource,
                          VertexConsumer buffer, boolean isReRender, float partialTick, int light, int overlay, int colour) {
        super.preRender(poseStack, mech, model, bufferSource, buffer, isReRender, partialTick, light, overlay, colour);
        show(model.topLevelBones(), pilotView(mech));
        updateReload(mech, partialTick);
    }

    private static void show(List<GeoBone> bones, boolean inside) {
        for (GeoBone bone : bones) {
            bone.setHidden(inside && (armPass ? !punchArm(bone) : bone.getName().endsWith("_monitor") != monitorPass));
            bone.setChildrenHidden(false);
            show(bone.getChildBones(), inside);
        }
    }

    private static boolean punchArm(GeoBone bone) {
        for (GeoBone b = bone; b != null; b = b.getParent()) {
            String name = b.getName();
            if (forearmsOnly ? name.equals("Lower arm") || name.equals("Lower_arm2") : name.equals("Rarm") || name.equals("Larm")) return !bone.getName().endsWith("_monitor");
        }
        return false;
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
        aim(mech, bone, partialTick);
        poseStack.pushPose();
        if (upperBody(bone)) {
            // 銃口が視線を向くよう、脚は残して胴と両腕をまとめてひねる。コックピットでは目を軸にして視点からずらさない
            Vector3f axis = drawingCockpit
                    ? eyeNow(getGeoModel().getBone("Body").orElseThrow()) : new Vector3f(0, 0, WAIST_Z);
            poseStack.translate(axis.x / 16, 0, axis.z / 16);
            poseStack.mulPose(Axis.YP.rotationDegrees(-twist(mech, partialTick)));
            poseStack.translate(-axis.x / 16, 0, -axis.z / 16);
        }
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
        // yRotO は tickRidden で毎 tick 上書きされて補間されないので、ひねりと同じ胴の向きを使う
        float yaw = Mth.rotLerp(partialTick, mech.yBodyRotO, mech.yBodyRot);

        if (!(mc.getEntityRenderDispatcher().getRenderer(mech) instanceof GrauwolfRenderer renderer)) return;
        // 静止姿勢の目がカメラに重なる位置へ置く。胴体の動きは renderRecursively で打ち消すので、操縦席は視点から一切ずれない
        var eye = mc.player.getEyePosition(partialTick).subtract(camera);
        poseStack.translate(eye.x, eye.y, eye.z);
        poseStack.mulPose(Axis.YP.rotationDegrees(-yaw));
        poseStack.translate(0, -EYE.y * 1.0875F / 16, EYE.z * 1.0875F / 16);
        poseStack.mulPose(Axis.YP.rotationDegrees(yaw));
        drawingCockpit = true;
        // 格闘中や銃を構えた腕はモニターより奥にあるので、先に描いて画面に映す
        if (mech.punching() || !gun(mech).isEmpty()) {
            armPass = true;
            forearmsOnly = !gun(mech).isEmpty();
            renderer.render(mech, yaw, partialTick, poseStack, buffers, LightTexture.FULL_BRIGHT);
            buffers.endBatch();
            armPass = false;
            forearmsOnly = false;
        }
        // 次に monitor だけを深度に書く。内側から見るので裏面も描く
        monitorPass = true;
        RenderSystem.disableCull();
        renderer.render(mech, yaw, partialTick, poseStack,
                type -> buffers.getBuffer(RenderType.waterMask()), LightTexture.FULL_BRIGHT);
        buffers.endBatch();
        RenderSystem.enableCull();
        monitorPass = false;
        renderer.render(mech, yaw, partialTick, poseStack, buffers, LightTexture.FULL_BRIGHT);
        buffers.endBatch();
        // 起動中は monitor の面だけに演出を重ねる
        float boot = mech.bootTicks(partialTick);
        if (boot < MonitorBoot.END) {
            MonitorBoot panels = new MonitorBoot();
            monitorPass = true;
            renderer.render(mech, yaw, partialTick, poseStack, type -> panels, LightTexture.FULL_BRIGHT);
            monitorPass = false;
            panels.draw(buffers, new Vector3f(event.getCamera().getLookVector()), boot);
        }
        drawingCockpit = false;
        MonitorHud.draw(buffers, mech, eye, yaw + twist(mech, partialTick), partialTick); // 計器は胴と一緒に向く
    }
}
