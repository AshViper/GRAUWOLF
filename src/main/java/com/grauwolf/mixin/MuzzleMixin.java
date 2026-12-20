package com.grauwolf.mixin;

import com.grauwolf.client.Muzzle;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** TaCZ が三人称の銃を描くたびに、その銃モデルの銃口の位置を受け取る。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.renderer.item.GunItemRendererWrapper", remap = false)
public class MuzzleMixin {
    @Inject(method = "captureThirdPersonMuzzle(Lorg/joml/Matrix4f;)V", at = @At("HEAD"))
    private static void grauwolf$muzzle(Matrix4f pose, CallbackInfo ci) {
        Muzzle.capture(pose);
    }
}
