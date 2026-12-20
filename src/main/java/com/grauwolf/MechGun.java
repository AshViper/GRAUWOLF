package com.grauwolf;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.lang.reflect.Field;
import java.util.Optional;
import java.util.function.Supplier;

/** 機体が持つ TaCZ の銃をサーバーで操作する。任意依存なのでリフレクションで呼ぶ。 */
public final class MechGun {
    private static final String[] FIELDS = {"data", "draw", "shoot", "reload", "bolt", "aim"};

    /** TaCZ は 1 体に銃 1 丁分の状態しか持たないので、左手の分をもう 1 組作る。 */
    static Object[] newState(GrauwolfEntity mech) {
        try {
            String pkg = "com.tacz.guns.entity.shooter.";
            Class<?> holder = Class.forName(pkg + "ShooterDataHolder");
            Class<?> drawing = Class.forName(pkg + "LivingEntityDrawGun");
            Class<?> shooting = Class.forName(pkg + "LivingEntityShoot");
            Object data = holder.getConstructor().newInstance();
            holder.getMethod("initialData").invoke(data);
            Object draw = drawing.getConstructor(LivingEntity.class, holder).newInstance(mech, data);
            Object shoot = shooting.getConstructor(LivingEntity.class, holder, drawing).newInstance(mech, data, draw);
            Object reload = Class.forName(pkg + "LivingEntityReload")
                    .getConstructor(LivingEntity.class, holder, drawing, shooting).newInstance(mech, data, draw, shoot);
            Object bolt = Class.forName(pkg + "LivingEntityBolt")
                    .getConstructor(holder, LivingEntity.class, drawing, shooting).newInstance(data, mech, draw, shoot);
            Object aim = Class.forName(pkg + "LivingEntityAim")
                    .getConstructor(LivingEntity.class, holder).newInstance(mech, data);
            return new Object[] {data, draw, shoot, reload, bolt, aim};
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の左手の状態を作れません", e);
            return null;
        }
    }

    private static Field field(String name) throws ReflectiveOperationException {
        Field field = LivingEntity.class.getDeclaredField("tacz$" + name);
        field.setAccessible(true);
        return field;
    }

    /** TaCZ の状態を state と入れ替える。もう一度呼ぶと戻る。 */
    static void swap(GrauwolfEntity mech, Object[] state) {
        try {
            for (int i = 0; i < FIELDS.length; i++) {
                var field = field(FIELDS[i]);
                Object mine = field.get(mech);
                field.set(mech, state[i]);
                state[i] = mine;
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("TaCZ の状態を入れ替えられません", e);
        }
    }

    /** 左手の銃のリロード・ボルト・照準を進める（右手の分は TaCZ が毎 tick 進める）。 */
    static void tick(GrauwolfEntity mech) {
        try {
            // swap の後なので、左手の分は控えの配列ではなく機体に付いている方
            Object[] state = new Object[FIELDS.length];
            for (int i = 0; i < FIELDS.length; i++) state[i] = field(FIELDS[i]).get(mech);
            Object reload = state[3].getClass().getMethod("tickReloadState").invoke(state[3]);
            state[4].getClass().getMethod("tickBolt").invoke(state[4]);
            state[5].getClass().getMethod("tickAimingProgress").invoke(state[5]);
            // TaCZ は右手のリロードしか同期しないので、左手の分は機体で送る
            String phase = ((Enum<?>) reload.getClass().getMethod("getStateType").invoke(reload)).name();
            mech.syncLeftReload(phase, (long) reload.getClass().getMethod("getCountDown").invoke(reload));
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の左手の銃を進められません", e);
        }
    }

    public static boolean pistol(ItemStack stack) {
        return type(stack).equals("pistol");
    }

    private static String type(ItemStack stack) {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        return type(ResourceLocation.parse(data.getString("GunId")));
    }

    static String type(ResourceLocation gunId) {
        try {
            var index = (Optional<?>) Class.forName("com.tacz.guns.api.TimelessAPI")
                    .getMethod("getCommonGunIndex", ResourceLocation.class)
                    .invoke(null, gunId);
            if (index.isEmpty()) return "";
            return (String) index.get().getClass().getMethod("getType").invoke(index.get());
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の銃の種類を調べられません", e);
            return "";
        }
    }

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
        // 左手の状態には左手の銃を渡す。後から呼ばれるので getMainHandItem は使えない
        Supplier<Object> gun = mech.leftActive() ? mech::getOffhandItem : mech::getMainHandItem;
        call(mech, "draw", new Class<?>[] {Supplier.class}, gun);
    }

    static void reload(GrauwolfEntity mech) {
        call(mech, "reload", new Class<?>[0]);
    }

    static void aim(GrauwolfEntity mech, boolean aiming) {
        call(mech, "aim", new Class<?>[] {boolean.class}, aiming);
    }

    /** 右手の銃の可変倍率の照準器を次の倍率にする。内蔵の照準器は対象外。 */
    static void zoom(GrauwolfEntity mech) {
        ItemStack gun = mech.getMainHandItem();
        if (!GrauwolfEntity.isGun(gun)) return;
        try {
            Class<?> gunApi = Class.forName("com.tacz.guns.api.item.IGun");
            Class<?> type = Class.forName("com.tacz.guns.api.item.attachment.AttachmentType");
            var registries = mech.level().registryAccess();
            ItemStack scope = (ItemStack) gunApi.getMethod("getAttachment", HolderLookup.Provider.class, ItemStack.class, type)
                    .invoke(gun.getItem(), registries, gun, type.getField("SCOPE").get(null));
            if (scope.isEmpty()) return;
            Class<?> api = Class.forName("com.tacz.guns.api.item.IAttachment");
            int zoom = (int) api.getMethod("getZoomNumber", ItemStack.class).invoke(scope.getItem(), scope);
            api.getMethod("setZoomNumber", ItemStack.class, int.class).invoke(scope.getItem(), scope, (zoom + 1) % 1000);
            gunApi.getMethod("installAttachment", HolderLookup.Provider.class, ItemStack.class, ItemStack.class)
                    .invoke(gun.getItem(), registries, gun, scope);
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の照準器の倍率を切り替えられません", e);
        }
    }

    /** 引き金を引いている間、毎 tick 呼ぶ。TaCZ の ShootResult の名前を返す（呼べなければ null）。 */
    // shortcut: 毎 tick 1 回なので連射は 1200rpm が上限。超える銃を使うなら撃つ回数を増やす
    static String shoot(GrauwolfEntity mech, LivingEntity pilot) {
        Supplier<Float> pitch = () -> Mth.clamp(pilot.getXRot(), -50, 35);
        Supplier<Float> yaw = pilot::getYRot;
        Object result = call(mech, "shoot", new Class<?>[] {Supplier.class, Supplier.class}, pitch, yaw);
        if (result == null) return null;
        String name = ((Enum<?>) result).name();
        switch (name) {
            case "NOT_DRAW", "UNKNOWN_FAIL" -> draw(mech); // 取り出していない銃（持ち替え・読み直し）は TaCZ が黙って UNKNOWN_FAIL を返す
            case "NEED_BOLT" -> call(mech, "bolt", new Class<?>[0]);
            case "NO_AMMO" -> reload(mech);
        }
        return name;
    }

    static boolean auto(ItemStack gun) {
        return gun.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("GunFireMode").equals("AUTO");
    }

    /** 直前に撃った銃が次を撃てるまでのミリ秒。 */
    static long cooldown(GrauwolfEntity mech) {
        try {
            Object shoot = field("shoot").get(mech);
            return (long) shoot.getClass().getMethod("getShootCoolDown").invoke(shoot);
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("TaCZ の連射間隔を読めません", e);
            return 0;
        }
    }
}
