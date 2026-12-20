package com.grauwolf.mixin;

import com.grauwolf.client.GunAnim;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 機体の銃を TaCZ がどこに描いたかを覚える（弾倉へ手を伸ばすのに使う）。 */
@Pseudo
@Mixin(targets = "com.tacz.guns.client.model.BedrockGunModel", remap = false)
public class GunPoseMixin {
    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemStack;"
            + "Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/client/renderer/RenderType;IIFFFF"
            + "Lnet/minecraft/client/renderer/MultiBufferSource;)V", at = @At("HEAD"))
    private void grauwolf$mechGun(PoseStack pose, ItemStack stack, ItemDisplayContext context, RenderType type,
                                  int light, int overlay, float red, float green, float blue, float alpha,
                                  MultiBufferSource buffers, CallbackInfo ci) {
        if (GunAnim.drawing) GunAnim.drawn = new Matrix4f(pose.last().pose());
    }
}
