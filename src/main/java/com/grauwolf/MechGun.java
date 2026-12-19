package com.grauwolf;

import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.component.CustomData;

import java.util.function.Supplier;

/** 機体が持つ TaCZ の銃をサーバーで操作する。任意依存なのでリフレクションで呼ぶ。 */
final class MechGun {
    private static Object operator(GrauwolfEntity mech) throws ReflectiveOperationException {
        return Class.forName("com.tacz.guns.api.entity.IGunOperator")
                .getMethod("fromLivingEntity", LivingEntity.class).invoke(null, mech);
    }

    private static Object call(GrauwolfEntity mech, String name, Class<?>[] types, Object... args) {
        try {
            return Class.forName("com.tacz.guns.api.entity.IGunOperator").getMethod(name, types).invoke(operator(mech), args);
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の {} を呼べません", name, e);
            return null;
        }
    }

    static void draw(GrauwolfEntity mech) {
        call(mech, "draw", new Class<?>[] {Supplier.class}, (Supplier<Object>) mech::getMainHandItem);
    }

    static void reload(GrauwolfEntity mech) {
        call(mech, "reload", new Class<?>[0]);
    }

    static void aim(GrauwolfEntity mech, boolean aiming) {
        call(mech, "aim", new Class<?>[] {boolean.class}, aiming);
    }

    /** 引き金を引いている間、毎 tick 呼ぶ。引き続けるなら true。 */
    // shortcut: 毎 tick 1 回なので連射は 1200rpm が上限。超える銃を使うなら撃つ回数を増やす
    static boolean shoot(GrauwolfEntity mech, LivingEntity pilot) {
        Supplier<Float> pitch = () -> Mth.clamp(pilot.getXRot(), -50, 35);
        Supplier<Float> yaw = pilot::getYRot;
        Object result = call(mech, "shoot", new Class<?>[] {Supplier.class, Supplier.class}, pitch, yaw);
        if (result == null) return false;
        switch (((Enum<?>) result).name()) {
            case "NOT_DRAW" -> draw(mech);
            case "NEED_BOLT" -> call(mech, "bolt", new Class<?>[0]);
            case "NO_AMMO" -> reload(mech);
            case "SUCCESS" -> {
                // 単発とバーストは引き直すまで次を撃たない
                return mech.getMainHandItem().getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                        .copyTag().getString("GunFireMode").equals("AUTO");
            }
        }
        return true;
    }
}
