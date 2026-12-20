package com.grauwolf.mixin;

import com.grauwolf.client.GunSight;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** TaCZ の熱源の抽出は本人が銃を構えている時しか働かないので、機体の熱線照準器を覗いている間も働かせる。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.renderer.scope.ScopeThermalRenderer", remap = false)
public class ScopeThermalMixin {
    @Inject(method = "enabled()Z", at = @At("RETURN"), cancellable = true)
    private static void grauwolf$mechScope(CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() && GunSight.thermal()) cir.setReturnValue(true);
    }
}
