package com.grauwolf.mixin;

import com.grauwolf.client.GunAnim;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** TaCZ は一人称以外の銃を組み立て済みの形で描き、部品の動きが出ないので、機体の銃では使わせない。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.renderer.item.ExternalGunItemVboRenderer", remap = false)
public class StaticGunMixin {
    @Inject(method = "tryRender", at = @At("HEAD"), cancellable = true)
    private static void grauwolf$mechGun(CallbackInfoReturnable<Object> cir) throws ReflectiveOperationException {
        if (!GunAnim.drawing) return;
        cir.setReturnValue(Class.forName("com.tacz.guns.client.renderer.item.StaticGunRenderResult")
                .getField("UNSUPPORTED").get(null));
    }
}
