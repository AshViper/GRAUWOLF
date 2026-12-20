package com.grauwolf.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** 暗視・熱線の照準器の映像を、TaCZ のレンズ用シェーダーで画面全体にかける。 */
final class GunVision {
    private static TextureTarget copy;

    /** config は TaCZ の ScopeLensConfig、mode は ScopeVisionMode（1,2 が暗視、3 以降が熱線）。 */
    static void draw(Object config, int mode) throws ReflectiveOperationException {
        var field = Class.forName("com.tacz.guns.client.renderer.scope.ScopeLensRenderer").getDeclaredField("shader");
        field.setAccessible(true);
        ShaderInstance shader = (ShaderInstance) field.get(null);
        if (shader == null) return;
        Class<?> thermal = Class.forName("com.tacz.guns.client.renderer.scope.ScopeThermalRenderer");

        var main = Minecraft.getInstance().getMainRenderTarget();
        int w = main.width, h = main.height;
        if (copy == null) copy = new TextureTarget(w, h, false, Minecraft.ON_OSX);
        else if (copy.width != w || copy.height != h) copy.resize(w, h, Minecraft.ON_OSX);
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, copy.frameBufferId);
        GlStateManager._glBlitFrameBuffer(0, 0, w, h, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        main.bindWrite(false);

        RenderSystem.setShaderTexture(0, copy.getColorTextureId());
        RenderSystem.setShaderTexture(1, (int) thermal.getMethod("textureOr", int.class, int.class, int.class)
                .invoke(null, copy.getColorTextureId(), w, h));
        RenderSystem.setShaderTexture(2, copy.getColorTextureId());
        shader.safeGetUniform("ScreenSize").set((float) w, (float) h);
        shader.safeGetUniform("LensCenter").set(0.5F, 0.5F);
        shader.safeGetUniform("LensRadius").set(1F, 1F);
        shader.safeGetUniform("ContourReady").set(0);
        for (String off : new String[] {"Distortion", "Aberration", "EdgeWidth", "VignetteStrength", "VignetteWidth"}) {
            shader.safeGetUniform(off).set(0F);
        }
        shader.safeGetUniform("LensTint").set(1F, 1F, 1F);
        shader.safeGetUniform("VisionMode").set(mode);
        shader.safeGetUniform("VisionGain").set((float) config.getClass().getMethod("getVisionGain").invoke(config));
        shader.safeGetUniform("VisionNoise").set((float) config.getClass().getMethod("getVisionNoise").invoke(config));
        shader.safeGetUniform("SensorTime").set((Util.getMillis() % 60000) / 1000F);
        boolean ready = (boolean) thermal.getMethod("isReady", int.class, int.class).invoke(null, w, h);
        shader.safeGetUniform("ThermalReady").set(ready ? 1 : 0);

        RenderSystem.backupProjectionMatrix();
        RenderSystem.setProjectionMatrix(new Matrix4f(), VertexSorting.ORTHOGRAPHIC_Z);
        var view = RenderSystem.getModelViewStack();
        view.pushMatrix();
        view.identity();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.disableBlend();
        RenderSystem.setShader(() -> shader);
        var out = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
        out.addVertex(-1, -1, 0);
        out.addVertex(1, -1, 0);
        out.addVertex(1, 1, 0);
        out.addVertex(-1, 1, 0);
        BufferUploader.drawWithShader(out.buildOrThrow());
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        view.popMatrix();
        RenderSystem.applyModelViewMatrix();
        RenderSystem.restoreProjectionMatrix();
    }
}
