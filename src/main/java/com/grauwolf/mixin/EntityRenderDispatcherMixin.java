package com.grauwolf.mixin;

import com.grauwolf.GrauwolfEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** F3+B の標準の枠は機体には出さない。実際の当たり (黄色) は GrauwolfRenderer が描く。 */
@Mixin(EntityRenderDispatcher.class)
public class EntityRenderDispatcherMixin {
    @Inject(method = "renderHitbox", at = @At("HEAD"), cancellable = true)
    private static void grauwolf$skip(PoseStack poseStack, VertexConsumer buffer, Entity entity, float partialTick,
                                      float red, float green, float blue, CallbackInfo ci) {
        if (entity instanceof GrauwolfEntity) ci.cancel();
    }
}
