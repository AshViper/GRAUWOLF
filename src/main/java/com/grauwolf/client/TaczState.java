package com.grauwolf.client;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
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
