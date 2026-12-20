package com.grauwolf.client;

import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.OverlayTexture;
import software.bernie.geckolib.util.RenderUtil;
import com.grauwolf.Grauwolf;
import com.grauwolf.GrauwolfEntity;
import com.grauwolf.MechGun;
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
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.CustomData;
import org.joml.Matrix4f;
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
import software.bernie.geckolib.renderer.layer.AutoGlowingGeoLayer;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;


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
    private static boolean panelPass;  // 操作盤だけ
    private static boolean windowPass; // 窓にした画面だけ（monitorPass と併用）
    private static boolean forearmsOnly; // 銃を構えた上腕は目の前を塞ぐので、コックピットには前腕から先だけ映す
    private Legs legs;                   // 描画中の機体の脚

    @Override
    public boolean shouldRender(GrauwolfEntity entity, Frustum frustum, double x, double y, double z) {
        return !entity.hidden() && super.shouldRender(entity, frustum, x, y, z);
    }

    public GrauwolfRenderer(EntityRendererProvider.Context context) {
        super(context, new DefaultedEntityGeoModel<>(ResourceLocation.fromNamespaceAndPath(Grauwolf.MODID, "k7_grauwolf")));
        // ランプ類は暗くても光る（k7_grauwolf_glowmask.png）
        addRenderLayer(new AutoGlowingGeoLayer<>(this) {
            @Override
            public void render(PoseStack poseStack, GrauwolfEntity mech, BakedGeoModel model, RenderType renderType,
                               MultiBufferSource buffers, VertexConsumer buffer, float partialTick, int light, int overlay) {
                // monitor の描画は深度や起動演出だけなので、重ねて描かない
                if (!monitorPass) super.render(poseStack, mech, model, renderType, buffers, buffer, partialTick, light, overlay);
            }
        });
        addRenderLayer(gunLayer(false));
        addRenderLayer(gunLayer(true));
        addRenderLayer(new StickerLayer(this, () -> !monitorPass));
    }

    private BlockAndItemGeoLayer<GrauwolfEntity> gunLayer(boolean left) {
        return new BlockAndItemGeoLayer<>(this) {
            @Override
            protected ItemStack getStackForBone(GeoBone bone, GrauwolfEntity mech) {
                // 掴むまでは右肩の後ろ、掴んだら手の中
                // 左手の銃は左肩の後ろ。Body の層は 1 ボーン 1 個なので左右で層を分ける
                if (!monitorPass && !left && (mech.mining() || GrauwolfEntity.isMelee(mech.getMainHandItem())
                        || com.grauwolf.PackWeapons.shield(mech.getMainHandItem()) || com.grauwolf.PackWeapons.throwable(mech.getMainHandItem()))) {
                    return bone.getName().equals(sheathed(mech) ? "Body" : "hand") ? mech.getMainHandItem() : null;
                }
                if (monitorPass || !bone.getName().equals(mech.gunDraw(Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false)) < 0.5F ? "Body" : left ? "hand3" : "hand")) return null;
                ItemStack gun = left ? mech.getOffhandItem() : mech.getMainHandItem();
                return GrauwolfEntity.isGun(gun) ? gun : null;
            }

            @Override
            protected ItemDisplayContext getTransformTypeForStack(GeoBone bone, ItemStack stack, GrauwolfEntity mech) {
                return ItemDisplayContext.THIRD_PERSON_RIGHT_HAND; // 左手でも銃の向きと握りは同じ
            }

            @Override
            protected void renderStackForBone(PoseStack poseStack, GeoBone bone, ItemStack stack, GrauwolfEntity mech,
                                              MultiBufferSource buffers, float partialTick, int light, int overlay) {
                if (com.grauwolf.PackWeapons.flashShield(stack)) {
                    poseStack.translate(0, -GUN_GRIP / 16, 0);
                    // 腕の回転を打ち消して、盾はいつも立てて表を前へ向ける
                    GeoBone lower = bone.getParent();
                    poseStack.mulPose(rotation(lower.getParent()).mul(rotation(lower)).invert()
                            .rotateY(MeleeMotion.shieldYaw(mech) * Mth.DEG_TO_RAD));
                    poseStack.scale(SHIELD_SCALE, SHIELD_SCALE, SHIELD_SCALE);
                    poseStack.translate(-1F / 16, 3.5F / 16, -1.75F / 16); // lrtactical の表示位置から取っ手を手に合わせる
                    super.renderStackForBone(poseStack, bone, stack, mech, buffers, partialTick, light, overlay);
                    return;
                }
                if (!GrauwolfEntity.isGun(stack)) { // ツルハシと近接武器
                    if (bone.getName().equals("Body")) { // 右腰に提げる。刃は後ろ下がり
                        poseStack.translate(HIP.x / 16, HIP.y / 16, HIP.z / 16);
                        poseStack.mulPose(Axis.XP.rotationDegrees(-135));
                    } else poseStack.translate(0, -GUN_GRIP / 16, 0);
                    poseStack.mulPose(Axis.XP.rotationDegrees(-90));
                    poseStack.scale(GUN_SCALE, GUN_SCALE, GUN_SCALE);
                    super.renderStackForBone(poseStack, bone, stack, mech, buffers, partialTick, light, overlay);
                    return;
                }
                if (bone.getName().equals("Body")) {
                    poseStack.translate((left ? -SHOULDER.x : SHOULDER.x) / 16, SHOULDER.y / 16, SHOULDER.z / 16);
                    poseStack.mulPose(Axis.XP.rotationDegrees(-90)); // 銃口を下に
                } else {
                    poseStack.translate(0, -GUN_GRIP / 16, 0);
                    // 腕がどんな角度でも銃口の向きは手の回転を打ち消して決める。掴んだ時の下向きから照準の上下どおり正面へ
                    GeoBone lower = bone.getParent();
                    if (!carried(mech).isEmpty()) {
                        float ready = (float) Mth.smoothstep(Mth.clamp(mech.gunDraw(partialTick) * 2 - 1, 0, 1));
                        poseStack.mulPose(rotation(lower.getParent()).mul(rotation(lower)).invert()
                                .rotateX(Mth.lerp(ready, -Mth.HALF_PI, -pitch(mech, partialTick))));
                    }
                }
                // 二丁持ちは上を内へ倒して、正面から八の字に見えるようにする
                if (bone.getName().startsWith("hand") && GrauwolfEntity.isGun(mech.getOffhandItem()) && !TaczState.hipFired(stack)) {
                    poseStack.mulPose(Axis.ZP.rotationDegrees((left ? -DUAL_CANT : DUAL_CANT)
                            * Mth.clamp(mech.gunDraw(partialTick) * 2 - 1, 0, 1)));
                }
                if (TaczState.hipFired(stack)) poseStack.mulPose(Axis.XP.rotationDegrees(-90));
                poseStack.translate(0, 4F / 16, -6F / 16); // TaCZ の表示位置のずれを戻して、握りを右手に合わせる
                poseStack.scale(GUN_SCALE, GUN_SCALE, GUN_SCALE);
                Muzzle.left = left;
                Muzzle.drawing = mech.getControllingPassenger() == Minecraft.getInstance().player && !gun(mech).isEmpty();
                GunAnim anim = anims.computeIfAbsent(mech, m -> new GunAnim[] {new GunAnim(), new GunAnim()})[left ? 1 : 0];
                // 肩に載せている間は動かさない
                if (bone.getName().equals("Body")) anim.stow();
                else {
                    var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
                    anim.apply(stack, (left ? mech.leftRecoil : mech.rightRecoil).shots,
                            (left ? mech.leftReload : mech.rightReload).phase,
                            data.getInt("GunCurrentAmmoCount") == 0 && !data.getBoolean("HasBulletInBarrel"), mech.leaving());
                }
                GunAnim.drawn = null;
                GunAnim.drawing = true;
                Muzzle.holder(mech);
                super.renderStackForBone(poseStack, bone, stack, mech, buffers, partialTick, light, overlay);
                Muzzle.holder(null);
                GunAnim.drawing = false;
                if (!left && anim.hand != null && GunAnim.drawn != null) { // 次に左腕を決める時のために胴の根元から見た位置で覚える
                    magPoints.put(mech, new Matrix4f(root).invert().transformPosition(GunAnim.drawn.transformPosition(new Vector3f(anim.hand))));
                }
                anim.clean();
                Muzzle.drawing = false;
            }
        };
    }

    private final Map<GrauwolfEntity, GunAnim[]> anims = new WeakHashMap<>(); // 右, 左
    private final Map<GrauwolfEntity, Vector3f> magPoints = new WeakHashMap<>(); // 左手を伸ばす先
    private final Matrix4f root = new Matrix4f(); // 描いている機体の根元の姿勢

    private static final float GUN_SCALE = 3.5F; // 人の手の銃を機体の大きさに合わせる
    private static final float SHIELD_SCALE = 2.5F; // 銃と同じ 3.5 倍だと盾が機体の背丈になる
    private static final float DUAL_CANT = 30;  // 二丁持ちで銃を傾ける角度
    private static final float GUN_GRIP = 4;     // 手首から握りまで（モデル px）
    private static final Vector3f SHOULDER = new Vector3f(32, 31, 33); // Body の軸から右肩の後ろの銃の握りまで（モデル px）

    private static final Vector3f HIP = new Vector3f(15, -2, 0); // Body の軸から右腰の近接武器の握りまで（モデル px）

    /** 近接武器は待機中（操縦者がいない間）だけ腰に提げ、搭乗して構える時に銃と同じ流れで手に取る。盾は手に持ったまま。 */
    private static boolean sheathed(GrauwolfEntity mech) {
        ItemStack held = mech.getMainHandItem();
        return GrauwolfEntity.isMelee(held) && !com.grauwolf.PackWeapons.shield(held)
                && mech.gunDraw(Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false)) < 0.5F;
    }

    /** 操縦中の機体が構える TaCZ の銃。無ければ空。 */
    static ItemStack gun(GrauwolfEntity mech) {
        return mech.gunDraw(0) >= 1 ? carried(mech) : ItemStack.EMPTY;
    }

    /** 操縦者が座った機体が持っている銃（肩に載せたままの間も含む）。 */
    private static ItemStack carried(GrauwolfEntity mech) {
        if (!(mech.getControllingPassenger() instanceof Player) || mech.boarding()) return ItemStack.EMPTY;
        ItemStack stack = mech.getMainHandItem();
        return GrauwolfEntity.isGun(stack) ? stack : ItemStack.EMPTY;
    }

    // 銃はロボットが持つので、本人の手と体は描かない（TaCZ の一人称描画より先に止める）
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hideHand(RenderHandEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getVehicle() instanceof GrauwolfEntity mech && !carried(mech).isEmpty()) {
            GunSight.render(event, mech);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void hidePilot(RenderPlayerEvent.Pre event) {
        // 乗り込み終わったら中の人は描かない（装甲からはみ出る）。持ち物画面の自分の姿は残す
        Minecraft mc = Minecraft.getInstance();
        if (event.getEntity().getVehicle() instanceof GrauwolfEntity mech && !mech.boarding() && !mech.leaving()
                && !(event.getEntity() == mc.player && mc.screen != null)) {
            event.setCanceled(true);
        }
    }

    // 右手を右肩の後ろの銃の握りへ届かせる姿勢（度）。SHOULDER を動かしたら求め直す
    private static final Map<String, Vector3f> REACH = Map.of(
            "Rarm", new Vector3f(208, 8, -2), "Lower arm", new Vector3f(101, 0, 0), "hand", new Vector3f());

    // 両手で構える姿勢（度）。右手は胸の右で握り、左手は前方の被筒に届くよう逆運動学で求めた値
    private static final Map<String, Vector3f> AIM = Map.of(
            "Rarm", new Vector3f(-15.4F, 48.3F, 1.2F), "Lower arm", new Vector3f(124.3F, 0, 0), "hand", new Vector3f(),
            "Larm", new Vector3f(65.6F, -47.4F, -11), "Lower_arm2", new Vector3f(33.4F, 0, 0), "hand3", new Vector3f());

    // 拳銃は TaCZ と同じく両手で握る（左手は右手の下に添える）。手首が右 (11, 92, -13)・左 (7, 89, -12) に来る角度
    private static final Map<String, Vector3f> PISTOL = Map.of(
            "Rarm", new Vector3f(11.2F, 43.8F, 1.2F), "Lower arm", new Vector3f(114.7F, 0, 0), "hand", new Vector3f(),
            "Larm", new Vector3f(45.8F, -67.1F, -11), "Lower_arm2", new Vector3f(68.2F, 0, 0), "hand3", new Vector3f());

    // 二丁持ちは右腕を前へ突き出す（左腕はこれの左右反転）
    private static final Map<String, Vector3f> DUAL = Map.of(
            "Rarm", new Vector3f(50, -12, 0), "Lower arm", new Vector3f(35, 0, 0), "hand", new Vector3f());

    // 二丁ミニガン: 肘を引いて腰の横で後部の握りを持つ
    private static final Map<String, Vector3f> DUAL_HIP = Map.of(
            "Rarm", new Vector3f(-21.8F, 29.4F, 15.9F), "Lower arm", new Vector3f(82.1F, 0, 0), "hand", new Vector3f());

    private static final Map<String, String> MIRROR = Map.of("Larm", "Rarm", "Lower_arm2", "Lower arm", "hand3", "hand");

    private static Vector3f mirror(Vector3f v) {
        return new Vector3f(v.x, -v.y, -v.z);
    }

    private static final float WAIST_Z = 13.075F; // Body の軸

    private static boolean upperBody(GeoBone bone) {
        String name = bone.getName();
        return name.equals("Body") || name.equals("Rarm") || name.equals("Larm");
    }

    /** 操縦中の上半身のひねり（度、右が正）。機体の向きから視線まで。銃の有無によらない。 */
    private static float twist(GrauwolfEntity mech, float partialTick) {
        boolean own = mech.getControllingPassenger() == Minecraft.getInstance().player;
        // フリー視点の間はコックピットを止めて、横のボタンに視線を向けられるようにする
        if (own && GrauwolfControls.freeLook) return heldTwist;
        float twist = freeTwist(mech, partialTick);
        if (own) heldTwist = twist;
        return twist;
    }

    private static float heldTwist, heldPitch;

    private static float freeTwist(GrauwolfEntity mech, float partialTick) {
        if (!(mech.getControllingPassenger() instanceof Player)) return 0;
        float body = Mth.rotLerp(partialTick, mech.yBodyRotO, mech.yBodyRot);
        float view = mech.getControllingPassenger().getViewYRot(partialTick);
        return Mth.clamp(Mth.wrapDegrees(view - body), -70, 70) * Mth.clamp(mech.gunDraw(partialTick) * 2 - 1, 0, 1);
    }

    private static Quaternionf rotation(GeoBone bone) {
        return new Quaternionf().rotationZYX(bone.getRotZ(), bone.getRotY(), bone.getRotX());
    }

    private static float pitch(GrauwolfEntity mech, float partialTick) {
        boolean own = mech.getControllingPassenger() == Minecraft.getInstance().player;
        if (own && GrauwolfControls.freeLook) return heldPitch; // 腕と銃も止める
        float pitch = Mth.clamp(mech.getControllingPassenger().getViewXRot(partialTick), -50, 35) * Mth.DEG_TO_RAD;
        if (own) heldPitch = pitch;
        return pitch;
    }

    private static Quaternionf degrees(Vector3f v) {
        return new Quaternionf().rotationZYX(v.z * Mth.DEG_TO_RAD, v.y * Mth.DEG_TO_RAD, v.x * Mth.DEG_TO_RAD);
    }

    /** 銃を持つ間は両腕を構えの姿勢にする。肩から上下に回すので両手の位置関係は変わらない。 */
    private void aim(GrauwolfEntity mech, GeoBone bone, float partialTick) {
        String name = bone.getName();
        boolean dual = GrauwolfEntity.isGun(mech.getOffhandItem());
        String source = dual ? MIRROR.getOrDefault(name, name) : name;
        boolean mirrored = !source.equals(name);
        // 腰の構えはコックピットから見えないので、自分の一人称では高い位置で持つ
        boolean cockpit = mech.getControllingPassenger() == Minecraft.getInstance().player
                && Minecraft.getInstance().options.getCameraType().isFirstPerson();
        Map<String, Vector3f> two = !cockpit && TaczState.hipFired(mech.getMainHandItem()) ? DUAL_HIP : DUAL;
        Vector3f pose = mirrored ? mirror(two.get(source)) : (dual ? two : MechGun.pistol(mech.getMainHandItem()) ? PISTOL : AIM).get(name);
        float draw = mech.gunDraw(partialTick);
        if (pose == null || draw == 0 || carried(mech).isEmpty()) return;
        boolean shoulder = name.equals("Rarm") || name.equals("Larm");
        float reach = (float) Mth.smoothstep(Math.min(1, draw * 2));  // 右手が肩の銃へ
        float ready = (float) Mth.smoothstep(Math.max(0, draw * 2 - 1)); // 掴んで構える
        Quaternionf q = degrees(pose);
        if (shoulder) q.premul(new Quaternionf().rotationX(-pitch(mech, partialTick)));
        // 両手持ちは左手が弾倉を替える。二丁持ちは各自の腕を下げる
        float reloading = !dual ? mech.rightReload.down : mirrored ? mech.leftReload.down : mech.rightReload.down;
        float down = dual && shoulder ? reloading : 0; // 両手持ちの左手は弾倉を追う（reach）
        if (down != 0) q.premul(new Quaternionf().rotationX(-40 * down * Mth.DEG_TO_RAD));
        if (dual && (name.equals("Lower_arm2") || name.equals("Lower arm"))) q.rotateX(-35 * reloading * Mth.DEG_TO_RAD);
        Vector3f via = mirrored ? mirror(REACH.get(source)) : REACH.get(name);
        Quaternionf from = via == null ? rotation(bone) : rotation(bone).slerp(degrees(via), reach);
        from.slerp(q, ready);
        Vector3f angles = new Matrix3f().set(from).getEulerAnglesZYX(new Vector3f()); // Quaternionf 版は大きい角度でずれる
        bone.setRotX(angles.x);
        bone.setRotY(angles.y);
        bone.setRotZ(angles.z);
        bone.setPosX(bone.getPosX() * (1 - ready));
        bone.setPosY(bone.getPosY() * (1 - ready));
        // 両手持ちは左手を前へ届かせるため、肩は前へ 10px せり出す
        bone.setPosZ(Mth.lerp(ready, bone.getPosZ(), shoulder && !dual ? -10 : 0)); // 二丁持ちは肩を出さない
    }

    // 片手 1 丁のリロード中は、左手を TaCZ の左手の位置（弾倉や槓桿）へ寄せる
    private boolean reaching(GrauwolfEntity mech) {
        return !GrauwolfEntity.isGun(mech.getOffhandItem()) && mech.gunDraw(0) >= 1
                && !mech.rightReload.phase.isEmpty() && magPoints.containsKey(mech);
    }

    private void pose(PoseStack poseStack, GrauwolfEntity mech, GeoBone bone, float partialTick) {
        String name = bone.getName();
        float grip = MeleeMotion.twoHand(mech, partialTick);
        boolean reaching = reaching(mech) || grip > 0;
        // 左腕は肩の番で肘と手首まで決めるので、後からは触らない
        if (reaching && (name.equals("Lower_arm2") || name.equals("hand3"))) return;
        aim(mech, bone, partialTick);
        MeleeMotion.apply(mech, bone, partialTick);
        if (!reaching || !name.equals("Larm")) return;
        for (GeoBone lower : bone.getChildBones()) {
            if (!lower.getName().equals("Lower_arm2")) continue;
            aim(mech, lower, partialTick);
            for (GeoBone end : lower.getChildBones()) {
                if (!end.getName().equals("hand3")) continue;
                aim(mech, end, partialTick);
                Vector3f target;
                if (grip > 0) target = handAt(bone, lower, end).lerp(gripBelow(bone), grip); // 刀の柄を右手の下から握る
                else {
                    // 胴の根元から見た位置を、この腕の親の座標（モデル px）に直す
                    target = new Matrix4f(poseStack.last().pose()).invert()
                            .transformPosition(root.transformPosition(new Vector3f(magPoints.get(mech)))).mul(16);
                    target = handAt(bone, lower, end).lerp(target, mech.rightReload.reach);
                }
                reach(bone, lower, end, target);
            }
        }
    }

    /** 左手首が target に来るように、肩と肘の角度を少しずつ寄せる。 */
    private static void reach(GeoBone upper, GeoBone lower, GeoBone hand, Vector3f target) {
        float[] angle = {upper.getRotX(), upper.getRotY(), lower.getRotX()};
        for (float step = 0.8F; step > 0.01F; step *= 0.75F) {
            for (int i = 0; i < 6; i++) {
                int axis = i % 3;
                float best = handAt(upper, lower, hand).distance(target), from = angle[axis];
                for (float next : new float[] {from + step, from - step}) {
                    turn(upper, lower, axis, next);
                    float distance = handAt(upper, lower, hand).distance(target);
                    if (distance < best) {
                        best = distance;
                        angle[axis] = next;
                    }
                }
                turn(upper, lower, axis, angle[axis]);
            }
        }
    }

    private static void turn(GeoBone upper, GeoBone lower, int axis, float value) {
        if (axis == 0) upper.setRotX(value);
        else if (axis == 1) upper.setRotY(value);
        else lower.setRotX(value);
    }

    /** 左腕から見て、右手の握りの柄尻側（右手首の真下 9px。右手は右腕より先に姿勢が決まっている）。 */
    private static Vector3f gripBelow(GeoBone leftUpper) {
        for (GeoBone upper : leftUpper.getParent().getChildBones()) {
            if (!upper.getName().equals("Rarm")) continue;
            for (GeoBone lower : upper.getChildBones()) {
                for (GeoBone hand : lower.getChildBones()) return handAt(upper, lower, hand, new Vector3f(0, -9, 0));
            }
        }
        return new Vector3f();
    }

    private static Vector3f handAt(GeoBone upper, GeoBone lower, GeoBone hand) {
        return handAt(upper, lower, hand, new Vector3f());
    }

    // 手首の位置（胴から見たモデル px）。eyeNow と同じ変換。local は手首からの相対（手の骨の座標系）
    private static Vector3f handAt(GeoBone upper, GeoBone lower, GeoBone hand, Vector3f local) {
        Vector3f point = new Vector3f(hand.getPivotX(), hand.getPivotY(), hand.getPivotZ()).add(local);
        for (GeoBone bone : new GeoBone[] {lower, upper}) {
            Vector3f pivot = new Vector3f(bone.getPivotX(), bone.getPivotY(), bone.getPivotZ());
            point.sub(pivot).rotate(new Quaternionf().rotationZYX(bone.getRotZ(), bone.getRotY(), bone.getRotX()))
                    .add(pivot).add(-bone.getPosX(), bone.getPosY(), bone.getPosZ());
        }
        return point;
    }

    /** TaCZ のリロードの進みから、腕の下げ具合を決める（銃の動きは GunAnim）。 */
    private static void updateReload(GrauwolfEntity mech, float partialTick) {
        boolean armed = !gun(mech).isEmpty();
        animate(mech.rightReload, armed ? TaczState.reload(mech) : null, partialTick);
        String left = mech.leftReloadPhase();
        animate(mech.leftReload, armed && GrauwolfEntity.isGun(mech.getOffhandItem()) && !left.equals("NOT_RELOADING")
                ? new TaczState.Reload(left, mech.leftReloadCountdown()) : null, partialTick);
    }

    private static void animate(GrauwolfEntity.ReloadAnim anim, TaczState.Reload reload, float partialTick) {
        if (reload == null) {
            anim.phase = "";
            anim.down = anim.reach = 0;
            return;
        }
        // 段階の長さは同期されないので、段階に入って最初に見た残り時間を全体とする
        if (!reload.phase().equals(anim.phase) || reload.left() > anim.total) {
            anim.phase = reload.phase();
            anim.total = Math.max(1, reload.left());
        }
        float t = Mth.clamp(1 - (reload.left() - partialTick * 50) / anim.total, 0, 1);
        boolean feeding = reload.phase().endsWith("FEEDING");
        anim.reach = feeding ? Math.min(1, Math.min(t, 1 - t) * 5)
                : reload.phase().startsWith("EMPTY") ? Mth.sin(t * Mth.PI) : 0;
        if (feeding) {
            // 弾倉へ手を伸ばし、下げて交換し、戻して挿す
            anim.down = Mth.sin(t * Mth.PI) * 0.75F + Math.min(1, t * 4) * Math.min(1, (1 - t) * 4) * 0.25F;
        } else {
            // 撃ち切りの時は槓桿を引くぶん、もう一度小さく手が動く
            anim.down = reload.phase().startsWith("EMPTY") ? Mth.sin(t * Mth.PI) * 0.3F : 0;
        }
    }

    private static boolean pilotView(GrauwolfEntity mech) {
        Minecraft mc = Minecraft.getInstance();
        return mc.options.getCameraType().isFirstPerson() && mc.player != null && mc.player.getVehicle() == mech && !mech.boarding() && !mech.leaving(); // 乗り降りの間は外の機体をそのまま見せる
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
            String name = bone.getName();
            boolean screen = name.endsWith("_monitor") || Cockpit.window(name);
            bone.setHidden(inside && (armPass ? !punchArm(bone)
                    : panelPass ? !inCockpit(bone) || Cockpit.window(name)
                    : windowPass ? !Cockpit.window(name)
                    : screen != monitorPass));
            if (name.startsWith("ctl_lever")) bone.setRotX(Cockpit.leverAngle(name.charAt(9) - '0'));
            bone.setChildrenHidden(false);
            show(bone.getChildBones(), inside);
        }
    }

    private static boolean inCockpit(GeoBone bone) {
        for (GeoBone b = bone; b != null; b = b.getParent()) if (b.getName().equals("cockpit")) return true;
        return false;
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
        if (mech.getControllingPassenger() instanceof Player) followBody(mech);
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

    /** 今の姿勢で目の位置がどれだけ動いたかを座席に反映する。操縦者の視界も、他人から見た搭乗者も機体に乗る。 */
    private void followBody(GrauwolfEntity mech) {
        getGeoModel().getBone("Body").ifPresent(body -> {
            Vector3f moved = eyeNow(body).sub(EYE).mul(1.0875F / 16);
            mech.seatOffset = new Vec3(-moved.x, moved.y + (legs == null ? 0 : legs.lift), -moved.z); // モデルは 180° 回して描かれる
        });
    }

    // アニメはこの直前に反映されるので、ここで打ち消すと遅れが出ない
    private static final ResourceLocation WRECK =
            ResourceLocation.fromNamespaceAndPath(Grauwolf.MODID, "textures/entity/k7_grauwolf_wreck.png");

    // 最初の爆発に紛れて焦げた姿に切り替える（残り火は k7_grauwolf_wreck_glowmask.png が光る）
    @Override
    public ResourceLocation getTextureLocation(GrauwolfEntity mech) {
        if (mech.deathTime > 4) return WRECK;
        if (mech.paint().isEmpty()) return super.getTextureLocation(mech);
        return ResourceLocation.fromNamespaceAndPath(Grauwolf.MODID, "textures/entity/k7_grauwolf_" + mech.paint() + ".png");
    }

    // 大破してもバニラの横倒しと赤い被せ色を出さない（被弾の赤は残す）
    @Override
    protected float getDeathMaxRotation(GrauwolfEntity mech) {
        return 0;
    }

    @Override
    public int getPackedOverlay(GrauwolfEntity mech, float u, float partialTick) {
        return OverlayTexture.pack(OverlayTexture.u(u), OverlayTexture.v(mech.hurtTime > 0 && mech.isAlive()));
    }

    @Override
    public void renderRecursively(PoseStack poseStack, GrauwolfEntity mech, GeoBone bone, RenderType renderType,
                                  MultiBufferSource bufferSource, VertexConsumer buffer, boolean isReRender,
                                  float partialTick, int light, int overlay, int colour) {
        GeoBone body = drawingCockpit && bone.getParent() == null
                ? getGeoModel().getBone("Body").orElse(null) : null;
        if (bone.getParent() == null && !isReRender) root.set(poseStack.last().pose());
        if (!isReRender) pose(poseStack, mech, bone, partialTick); // 発光の描き直しで姿勢を二重にかけない
        if (bone.getParent() == null) legs = Legs.update(mech, getGeoModel(), partialTick);
        poseStack.pushPose();
        // コックピットは視点に固定して描くので上下させない（目の高さは seatOffset が追う）
        if (bone.getParent() == null && !drawingCockpit) poseStack.translate(0, legs.lift / 1.0875F, 0);
        Float bend = legs.bend.get(bone.getName());
        float restX = bone.getRotX();
        if (bend != null) bone.setRotX(restX + bend);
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
        if (drawingCockpit && bone.getName().equals("cockpit")) {
            // 画面とボタンはこのボーンに載せて描く。アニメやひねりにそのまま付いてくる
            poseStack.pushPose();
            RenderUtil.prepMatrixForBone(poseStack, bone);
            Cockpit.pose.set(poseStack.last().pose());
            poseStack.popPose();
        }
        super.renderRecursively(poseStack, mech, bone, renderType, bufferSource, buffer, isReRender,
                partialTick, light, overlay, colour);
        if (bend != null) {
            bone.setRotX(restX);
            bone.resetStateChanges(); // 残すと GeckoLib がアニメ停止後に脚を静止姿勢へ戻さない
        }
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
        // 格闘中や銃を構えた腕はモニターより奥にあるので、窓の深度より先に描いて映す
        boolean drawing = mech.gunDraw(partialTick) > 0 && !carried(mech).isEmpty();
        if (mech.punching() || drawing) {
            armPass = true;
            forearmsOnly = drawing;
            renderer.render(mech, yaw, partialTick, poseStack, buffers, LightTexture.FULL_BRIGHT);
            buffers.endBatch();
            armPass = false;
            forearmsOnly = false;
        }
        // 操作盤は窓（monitor）に削られないよう先に描く。窓にした画面はその前に深度を書いて、盤を抜く
        monitorPass = windowPass = true;
        renderer.render(mech, yaw, partialTick, poseStack,
                type -> buffers.getBuffer(RenderType.waterMask()), LightTexture.FULL_BRIGHT);
        buffers.endBatch();
        monitorPass = windowPass = false;
        panelPass = true;
        renderer.render(mech, yaw, partialTick, poseStack, buffers, LightTexture.FULL_BRIGHT);
        buffers.endBatch();
        panelPass = false;
        Cockpit.draw(buffers, mech, eye, yaw + twist(mech, partialTick), partialTick, event.getCamera());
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
