package com.grauwolf.client;

import com.grauwolf.Grauwolf;
import com.grauwolf.GrauwolfEntity;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * 機体の銃に付いた TaCZ の照準器のレティクルと倍率を使う。
 * 本人が銃を持っていないと TaCZ は描かないので、レティクルを視点の位置に自分で描く。任意依存なのでリフレクション。
 */
@EventBusSubscriber(modid = Grauwolf.MODID, value = Dist.CLIENT)
public final class GunSight {
    /** attachment は照準器、zoom は切り替えた回数、index は TaCZ の ClientAttachmentIndex。 */
    private record Sight(ItemStack gun, ItemStack attachment, int zoom, Object index) {
    }

    private static boolean warned;

    /** 機体の銃に照準器が無ければ null。 */
    private static Sight sight(GrauwolfEntity mech) {
        ItemStack gun = GrauwolfRenderer.gun(mech);
        if (gun.isEmpty()) return null;
        try {
            Class<?> gunApi = Class.forName("com.tacz.guns.api.item.IGun");
            Class<?> type = Class.forName("com.tacz.guns.api.item.attachment.AttachmentType");
            Object scope = type.getField("SCOPE").get(null);
            Object item = gun.getItem();
            ItemStack attachment = (ItemStack) gunApi.getMethod("getAttachment", HolderLookup.Provider.class, ItemStack.class, type)
                    .invoke(item, mech.level().registryAccess(), gun, scope);
            if (attachment.isEmpty()) {
                attachment = (ItemStack) gunApi.getMethod("getBuiltinAttachment", ItemStack.class, type).invoke(item, gun, scope);
            }
            if (attachment.isEmpty()) return null;
            Class<?> attachmentApi = Class.forName("com.tacz.guns.api.item.IAttachment");
            Object id = attachmentApi.getMethod("getAttachmentId", ItemStack.class).invoke(attachment.getItem(), attachment);
            Optional<?> index = (Optional<?>) Class.forName("com.tacz.guns.api.TimelessAPI")
                    .getMethod("getClientAttachmentIndex", ResourceLocation.class).invoke(null, id);
            if (index.isEmpty()) return null;
            int zoom = (int) attachmentApi.getMethod("getZoomNumber", ItemStack.class).invoke(attachment.getItem(), attachment);
            return new Sight(gun, attachment, zoom, index.get());
        } catch (ReflectiveOperationException | ClassCastException e) {
            warn(e);
            return null;
        }
    }

    private static void warn(Exception e) {
        if (!warned) com.mojang.logging.LogUtils.getLogger().warn("TaCZ の照準器を読めません", e);
        warned = true;
    }

    private static Object get(Object target, String method) throws ReflectiveOperationException {
        return target.getClass().getMethod(method).invoke(target);
    }

    private static GrauwolfEntity ridden() {
        var player = Minecraft.getInstance().player;
        return player != null && player.getVehicle() instanceof GrauwolfEntity mech ? mech : null;
    }

    /** 照準器を覗いている最中か（自前のレティクルと十字の切り替えに使う）。 */
    static boolean looking() {
        GrauwolfEntity mech = ridden();
        return mech != null && Minecraft.getInstance().options.getCameraType().isFirstPerson()
                && TaczState.aiming(mech) > 0.1F && sight(mech) != null;
    }

    // 倍率と、照準器を描くときの画角
    @SubscribeEvent
    public static void fov(ViewportEvent.ComputeFov event) {
        GrauwolfEntity mech = ridden();
        if (mech == null || !Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        float aim = TaczState.aiming(mech);
        ItemStack gun = GrauwolfRenderer.gun(mech);
        if (aim <= 0 || gun.isEmpty()) return;
        try {
            if (event.usedConfiguredFov()) {
                float zoom = (float) Class.forName("com.tacz.guns.api.item.IGun")
                        .getMethod("getAimingZoom", ItemStack.class).invoke(gun.getItem(), gun);
                double zoomed = 2 * Math.atan(Math.tan(Math.toRadians(event.getFOV()) / 2) / Math.max(1, zoom));
                event.setFOV(Mth.lerp(aim, event.getFOV(), Math.toDegrees(zoomed)));
            } else {
                Sight sight = sight(mech);
                if (sight == null) return;
                float[] views = (float[]) get(sight.index, "getViewsFov");
                if (views != null && views.length > 0) {
                    event.setFOV(Mth.lerp(aim, event.getFOV(), views[sight.zoom % views.length]));
                }
            }
        } catch (ReflectiveOperationException e) {
            warn(e);
        }
    }

    /** 本人の手の代わりに、照準器のレティクルだけを描く。覗き込み位置（scope_view）が目に来るように置く。 */
    static void render(RenderHandEvent event, GrauwolfEntity mech) {
        if (TaczState.aiming(mech) <= 0.5F || event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND) return;
        Sight sight = sight(mech);
        if (sight == null) return;
        try {
            // 暗視・熱線は画面全体に映像をかけてから、上にレティクルを描く
            if (vision(sight) != 0) GunVision.draw(get(sight.index, "getScopeLens"), vision(sight));
            Object model = get(sight.index, "getAttachmentModel");
            ResourceLocation texture = (ResourceLocation) get(sight.index, "getModelTexture");
            if (model == null || texture == null) return;
            int[] views = (int[]) get(sight.index, "getViews");
            int view = views == null || views.length == 0 ? 0 : views[sight.zoom % views.length] - 1;
            List<?> path = (List<?>) model.getClass().getMethod("getScopeViewPath", int.class).invoke(model, view);
            if (path == null || sideDot(sight)) return;
            Method inverse = Class.forName("com.tacz.guns.client.event.FirstPersonRenderGunEvent")
                    .getDeclaredMethod("getPositioningNodeInverse", List.class);
            inverse.setAccessible(true);
            Method division = model.getClass().getDeclaredMethod("renderDivisionOnly", PoseStack.class,
                    ItemDisplayContext.class, RenderType.class, int.class, int.class, MultiBufferSource.class);
            division.setAccessible(true);
            // レンズの形をステンシルに書き、その内側だけにレティクルを描く（筒型の黒い外枠を出さない）
            Method lens = model.getClass().getDeclaredMethod("renderOcularStencil", PoseStack.class,
                    ItemDisplayContext.class, RenderType.class, int.class, int.class, boolean.class, MultiBufferSource.class);
            lens.setAccessible(true);
            Class<?> helper = Class.forName("com.tacz.guns.util.RenderHelper");

            PoseStack pose = event.getPoseStack();
            pose.pushPose();
            pose.translate(0, 1.5F, 0);
            pose.mulPose(Axis.ZP.rotationDegrees(180));
            pose.translate(0, 1.5F, 0);
            pose.mulPose((Matrix4f) inverse.invoke(null, path));
            pose.translate(0, -1.5F, 0);
            var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
            RenderType type = RenderType.entityCutout(texture);
            var context = ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
            buffers.endBatch();
            helper.getMethod("enableItemEntityStencilTest").invoke(null);
            RenderSystem.clearStencil(0);
            RenderSystem.clear(GL11.GL_STENCIL_BUFFER_BIT, Minecraft.ON_OSX);
            for (boolean scope : new boolean[] {false, true}) { // ドット側と筒側のレンズ
                // 併設の照準器を筒で覗く時は、ドット側のレンズを描かない（黒い影になる）
                if (!scope && (boolean) get(sight.index, "isScope") && (boolean) get(sight.index, "isSight")) continue;
                lens.invoke(model, pose, context, type, event.getPackedLight(), OverlayTexture.NO_OVERLAY, scope, buffers);
            }
            // 暗視・熱線の照準器は division 直下の板が黒い外枠。外してレティクル（子の発光部品）だけにする
            List<Object> frames = vision(sight) != 0 ? frames(model) : List.of();
            List<List<Object>> removed = frames.stream().map(cubes -> List.copyOf((List<?>) cubes))
                    .map(c -> (List<Object>) (List<?>) c).toList();
            frames.forEach(cubes -> ((List<?>) cubes).clear());
            try {
                division.invoke(model, pose, context, type, event.getPackedLight(), OverlayTexture.NO_OVERLAY, buffers);
                buffers.endBatch();
            } finally {
                for (int i = 0; i < frames.size(); i++) ((List<Object>) frames.get(i)).addAll(removed.get(i));
            }
            RenderSystem.stencilFunc(GL11.GL_ALWAYS, 0, 0xFF);
            helper.getMethod("disableItemEntityStencilTest").invoke(null);
            pose.popPose();
        } catch (ReflectiveOperationException e) {
            warn(e);
        }
    }

    /** TaCZ の ScopeVisionMode の番号。0 は普通のレンズ、1,2 が暗視、3 以降が熱線。 */
    private static int vision(Sight sight) throws ReflectiveOperationException {
        Object lens = get(sight.index, "getScopeLens");
        return lens == null ? 0 : ((Enum<?>) get(lens, "getVisionMode")).ordinal();
    }

    /** 熱線の照準器を覗いている最中か（TaCZ の熱源の抽出を働かせる）。 */
    public static boolean thermal() {
        if (!looking()) return false;
        try {
            return vision(sight(ridden())) >= 3;
        } catch (ReflectiveOperationException e) {
            warn(e);
            return false;
        }
    }

    /** 各 division ボーン自身の板（子は含まない）。 */
    private static List<Object> frames(Object model) throws ReflectiveOperationException {
        var field = model.getClass().getDeclaredField("divisionNodePaths");
        field.setAccessible(true);
        var cubes = new java.util.ArrayList<Object>();
        for (Object path : (List<?>) field.get(model)) {
            Object part = ((List<?>) path).get(((List<?>) path).size() - 1);
            cubes.add(part.getClass().getField("cubes").get(part));
        }
        return cubes;
    }

    /** 筒とドットの両方を持つ照準器で、今の倍率がドット側か（倍率が最大の方が筒）。 */
    private static boolean sideDot(Sight sight) throws ReflectiveOperationException {
        if (!(boolean) get(sight.index, "isScope") || !(boolean) get(sight.index, "isSight")) return false;
        float[] zooms = (float[]) get(sight.index, "getZoom");
        if (zooms == null || zooms.length == 0) return false;
        for (float other : zooms) if (other > zooms[sight.zoom % zooms.length]) return true;
        return false;
    }

    // バニラの十字はレティクルに重なるので消す。併設のドット側は TaCZ のレンズで切り抜けないので、ここで赤点を打つ
    @SubscribeEvent
    public static void crosshair(RenderGuiLayerEvent.Pre event) {
        if (!event.getName().equals(VanillaGuiLayers.CROSSHAIR) || !looking()) return;
        event.setCanceled(true);
        try {
            if (sideDot(sight(ridden()))) {
                var gui = event.getGuiGraphics();
                int x = gui.guiWidth() / 2, y = gui.guiHeight() / 2;
                gui.fill(x - 1, y - 1, x + 1, y + 1, 0xFFFF2020);
            }
        } catch (ReflectiveOperationException e) {
            warn(e);
        }
    }
}
