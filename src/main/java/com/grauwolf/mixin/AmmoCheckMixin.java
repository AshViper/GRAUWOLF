package com.grauwolf.mixin;

import com.grauwolf.GrauwolfEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 操縦者がクリエイティブなら、機体の銃もリロードに弾を要らなくする。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.entity.shooter.LivingEntityAmmoCheck", remap = false)
public class AmmoCheckMixin {
    @Shadow
    @Final
    private LivingEntity shooter;

    @Inject(method = "needCheckAmmo", at = @At("HEAD"), cancellable = true)
    private void grauwolf$creative(CallbackInfoReturnable<Boolean> cir) {
        if (shooter instanceof GrauwolfEntity mech && mech.getControllingPassenger() instanceof Player pilot
                && pilot.isCreative()) {
            cir.setReturnValue(false);
        }
    }
}
