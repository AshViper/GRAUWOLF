package com.grauwolf.mixin;

import com.grauwolf.client.GunAnim;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** TaCZ は一人称以外の銃をアニメの掛からない簡易モデルで描くので、機体の銃は本来のモデルで描かせる。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.util.RenderDistance", remap = false)
public class HighPolyMixin {
    @Inject(method = "inRenderHighPolyModelDistance", at = @At("HEAD"), cancellable = true)
    private static void grauwolf$mechGun(CallbackInfoReturnable<Boolean> cir) {
        if (GunAnim.drawing) cir.setReturnValue(true);
    }
}
