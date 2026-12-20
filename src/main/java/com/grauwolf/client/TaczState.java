package com.grauwolf.client;

import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.Optional;

/** TaCZ が同期している銃の状態。任意依存なのでリフレクションで読む。未導入や API の違いは「何もしていない」扱い。 */
final class TaczState {
    private static final Method OPERATOR, RELOAD, AIMING;

    static {
        Method operator = null, reload = null, aiming = null;
        if (ModList.get().isLoaded("tacz")) {
            try {
                Class<?> type = Class.forName("com.tacz.guns.api.entity.IGunOperator");
                operator = type.getMethod("fromLivingEntity", LivingEntity.class);
                reload = type.getMethod("getSynReloadState");
                aiming = type.getMethod("getSynAimingProgress");
            } catch (ReflectiveOperationException e) {
                com.mojang.logging.LogUtils.getLogger().warn("TaCZ の API が見つからないので、リロードと照準の表示を止めます", e);
                operator = null;
            }
        }
        OPERATOR = operator;
        RELOAD = reload;
        AIMING = aiming;
    }

    /** 腰だめで持つ前提の銃か。こういう銃は手の位置決めが 90 度寝ている。 */
    static boolean hipFired(ItemStack stack) {
        if (OPERATOR == null) return false;
        try {
            Optional<?> display = (Optional<?>) Class.forName("com.tacz.guns.api.TimelessAPI")
                    .getMethod("getGunDisplay", ItemStack.class).invoke(null, stack);
            return display.isPresent() && "minigun".equals(
                    display.get().getClass().getMethod("getThirdPersonAnimation").invoke(display.get()));
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    /** TaCZ の銃 HUD に出す情報。icon は銃のシルエット、capacity は装填できる弾数。 */
    record GunInfo(ResourceLocation icon, int capacity) {
    }

    /** 読めなければ null。 */
    static GunInfo info(ItemStack stack) {
        if (OPERATOR == null) return null;
        try {
            Class<?> api = Class.forName("com.tacz.guns.api.TimelessAPI");
            Optional<?> display = (Optional<?>) api.getMethod("getGunDisplay", ItemStack.class).invoke(null, stack);
            ResourceLocation id = ResourceLocation.tryParse(stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                    .copyTag().getString("GunId"));
            Optional<?> index = (Optional<?>) api.getMethod("getCommonGunIndex", ResourceLocation.class).invoke(null, id);
            if (display.isEmpty() || index.isEmpty()) return null;
            Object data = index.get().getClass().getMethod("getGunData").invoke(index.get());
            int capacity = (int) Class.forName("com.tacz.guns.util.AttachmentDataUtils")
                    .getMethod("getAmmoCountWithAttachment", ItemStack.class, data.getClass()).invoke(null, stack, data);
            return new GunInfo((ResourceLocation) display.get().getClass().getMethod("getHUDTexture").invoke(display.get()),
                    capacity);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** TaCZ の銃ごとの反動。撃ってからの経過に合わせて視点を跳ね上げる（CameraSetupEvent と同じ掛け方）。 */
    // shortcut: アタッチメントと照準倍率による反動の軽減は掛けない。必要なら RecoilModifier のキャッシュを通す
    static final class CameraRecoil {
        private final Object pitch, yaw;
        private final long start = System.currentTimeMillis();
        private double pitchO, yawO;

        private CameraRecoil(Object pitch, Object yaw) {
            this.pitch = pitch;
            this.yaw = yaw;
        }

        void apply(Entity player) {
            long time = System.currentTimeMillis() - start;
            double up = value(pitch, time, pitchO), side = value(yaw, time, yawO);
            player.setXRot(player.getXRot() - (float) (up - pitchO));
            player.setYRot(player.getYRot() - (float) (side - yawO));
            pitchO = up;
            yawO = side;
        }

        private static double value(Object spline, long time, double last) {
            if (spline == null) return last;
            try {
                Class<?> type = spline.getClass();
                if (!(boolean) type.getMethod("isValidPoint", double.class).invoke(spline, (double) time)) return last;
                return (double) type.getMethod("value", double.class).invoke(spline, (double) time);
            } catch (ReflectiveOperationException e) {
                return last;
            }
        }
    }

    /** 読めなければ null。 */
    static CameraRecoil recoil(ItemStack stack) {
        if (OPERATOR == null) return null;
        try {
            ResourceLocation id = ResourceLocation.tryParse(stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                    .copyTag().getString("GunId"));
            Optional<?> index = (Optional<?>) Class.forName("com.tacz.guns.api.TimelessAPI")
                    .getMethod("getCommonGunIndex", ResourceLocation.class).invoke(null, id);
            if (index.isEmpty()) return null;
            Object data = index.get().getClass().getMethod("getGunData").invoke(index.get());
            Object recoil = data.getClass().getMethod("getRecoil").invoke(data);
            return new CameraRecoil(recoil.getClass().getMethod("genPitchSplineFunction", float.class).invoke(recoil, 1F),
                    recoil.getClass().getMethod("genYawSplineFunction", float.class).invoke(recoil, 1F));
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の反動を読めません", e);
            return null;
        }
    }

    /** phase は TaCZ の ReloadState.StateType の名前、left はその段階の残りミリ秒。 */
    record Reload(String phase, long left) {
    }

    /** リロード中でなければ null。 */
    static Reload reload(LivingEntity entity) {
        if (OPERATOR == null) return null;
        try {
            Object state = RELOAD.invoke(OPERATOR.invoke(null, entity));
            String phase = ((Enum<?>) state.getClass().getMethod("getStateType").invoke(state)).name();
            if (phase.equals("NOT_RELOADING")) return null;
            return new Reload(phase, (long) state.getClass().getMethod("getCountDown").invoke(state));
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    /** 0（腰だめ）から 1（構えきり）。 */
    static float aiming(LivingEntity entity) {
        if (OPERATOR == null) return 0;
        try {
            return (float) AIMING.invoke(OPERATOR.invoke(null, entity));
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }
}
