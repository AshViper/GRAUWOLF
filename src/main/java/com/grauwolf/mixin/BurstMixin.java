package com.grauwolf.mixin;

import com.grauwolf.GrauwolfEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.function.BooleanSupplier;

/** 左手のバースト射撃の 2 発目以降も左手の銃で撃つ。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.util.CycleTaskHelper", remap = false)
public class BurstMixin {
    @ModifyVariable(method = "addCycleTask(Ljava/util/function/BooleanSupplier;JI)V", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static BooleanSupplier grauwolf$leftHand(BooleanSupplier task) {
        return GrauwolfEntity.keepHand(task);
    }
}
