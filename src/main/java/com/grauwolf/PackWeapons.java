package com.grauwolf;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.component.CustomData;

/** TaCZ の近接パック（LesRaisins の lrtactical）の武器。任意依存なのでアイテム ID と NBT で見分け、動作はリフレクションで呼ぶ。 */
public final class PackWeapons {
    private static String item(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static String data(ItemStack stack, String key) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString(key);
    }

    public static boolean flashShield(ItemStack stack) {
        return item(stack).equals("lrtactical:flash_shield");
    }

    public static boolean shield(ItemStack stack) {
        return flashShield(stack) || stack.getItem() instanceof ShieldItem;
    }

    /** 振る武器（パックを足した物もアイテムは melee 1 つ）。盾は殴りに使う。 */
    public static boolean melee(ItemStack stack) {
        return item(stack).equals("lrtactical:melee") || flashShield(stack);
    }

    public static boolean shortBlade(ItemStack stack) {
        String id = data(stack, "MeleeWeaponId");
        return id.contains("dagger") || id.contains("karambit") || id.contains("knife");
    }

    /** 投げる物。C4 は起爆装置が手に残る作りなので扱わない。 */
    public static boolean throwable(ItemStack stack) {
        return item(stack).equals("lrtactical:throwable") && !data(stack, "ThrowableId").contains("c4");
    }

    /** 機体の位置と向きから投げる。個数は lrtactical が減らす。 */
    static void throwOne(GrauwolfEntity mech, ItemStack stack) {
        try {
            var index = (java.util.Optional<?>) Class.forName("me.xjqsh.lrtactical.api.LrTacticalAPI")
                    .getMethod("getThrowableIndex", ItemStack.class).invoke(null, stack);
            if (index.isEmpty()) return;
            stack.getItem().getClass().getMethod("onThrow", net.minecraft.world.level.Level.class, LivingEntity.class,
                            ItemStack.class, Class.forName("me.xjqsh.lrtactical.item.index.ThrowableIndex"))
                    .invoke(stack.getItem(), mech.level(), mech, stack, index.get());
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("lrtactical の投てきを呼べません", e);
        }
    }

    /** 閃光盾の目くらまし。機体の正面 12 ブロックの相手に、盾と同じ効果を掛ける。 */
    static void flash(GrauwolfEntity mech, LivingEntity pilot) {
        try {
            Class<?> shield = Class.forName("me.xjqsh.lrtactical.item.FlashShieldItem");
            Object data = shield.getField("data").get(null);
            var apply = shield.getMethod("calculateAndApplyEffect", net.minecraft.world.entity.Entity.class,
                    LivingEntity.class, Class.forName("me.xjqsh.lrtactical.item.throwable.flash.StunThrowableData$StunData"));
            for (LivingEntity target : mech.level().getEntitiesOfClass(LivingEntity.class, mech.getBoundingBox().inflate(12),
                    e -> e != mech && e != pilot && e.isAlive() && !e.isSpectator())) {
                apply.invoke(null, mech, target, data);
            }
        } catch (ReflectiveOperationException e) {
            com.mojang.logging.LogUtils.getLogger().warn("lrtactical の閃光を呼べません", e);
        }
    }
}
