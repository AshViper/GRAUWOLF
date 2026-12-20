package com.grauwolf.client;

import com.grauwolf.Grauwolf;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.ParticleProvider;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.particle.SpriteSet;
import net.minecraft.client.particle.TextureSheetParticle;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;
import java.util.function.Supplier;
import org.joml.Quaternionf;

/** 投下の演出の粒。色・大きさの変化・寿命・向きだけが違うので 1 クラスにまとめる。 */
@EventBusSubscriber(modid = Grauwolf.MODID, value = Dist.CLIENT)
public class FxParticle extends TextureSheetParticle {
    private enum Facing { CAMERA, UPRIGHT, FLAT }

    private record Style(int life, float from, float to, int color, float alpha, boolean fade, boolean glow, Facing facing) {}

    private final Style style;
    private final float scale;

    private FxParticle(ClientLevel level, double x, double y, double z, double vx, double vy, double vz, Style style) {
        super(level, x, y, z);
        this.style = style;
        // 光点はサーバーが大きさを速度の欄で送る
        boolean sized = style.facing == Facing.CAMERA && style.life <= 3;
        scale = sized && vx > 0 ? (float) vx : 1;
        xd = sized ? 0 : vx;
        yd = sized ? 0 : vy;
        zd = sized ? 0 : vz;
        lifetime = style.life;
        friction = 0.92F;
        hasPhysics = false;
        quadSize = style.from * scale;
        alpha = style.alpha;
        setColor((style.color >> 16 & 255) / 255F, (style.color >> 8 & 255) / 255F, (style.color & 255) / 255F);
    }

    @Override
    public float getQuadSize(float partialTick) {
        float t = Math.min(1, (age + partialTick) / lifetime);
        return Mth.lerp(1 - (1 - t) * (1 - t), style.from, style.to) * scale; // 出だしが速い
    }

    @Override
    public void render(VertexConsumer buffer, Camera camera, float partialTick) {
        if (style.fade) alpha = style.alpha * (1 - Math.min(1, (age + partialTick) / lifetime));
        if (style.facing == Facing.CAMERA) {
            super.render(buffer, camera, partialTick);
        } else if (style.facing == Facing.UPRIGHT) {
            renderRotatedQuad(buffer, camera, new Quaternionf().rotationY(-camera.getYRot() * Mth.DEG_TO_RAD + Mth.PI), partialTick);
        } else { // 地面と平行な輪。上からも下からも見えるように 2 枚
            renderRotatedQuad(buffer, camera, new Quaternionf().rotationX(-Mth.HALF_PI), partialTick);
            renderRotatedQuad(buffer, camera, new Quaternionf().rotationX(Mth.HALF_PI), partialTick);
        }
    }

    @Override
    protected int getLightColor(float partialTick) {
        return style.glow ? 0xF000F0 : super.getLightColor(partialTick);
    }

    @Override
    public AABB getRenderBoundingBox(float partialTick) {
        return AABB.INFINITE; // 大きい輪が中心が画面外になっただけで消えないように
    }

    @Override
    public ParticleRenderType getRenderType() {
        return ParticleRenderType.PARTICLE_SHEET_TRANSLUCENT;
    }

    @SubscribeEvent
    public static void register(RegisterParticleProvidersEvent event) {
        add(event, Grauwolf.ORB, new Style(3, 1, 1, 0xFFB45A, 1, false, true, Facing.CAMERA));
        add(event, Grauwolf.BEAM, new Style(3, 1.02F, 1.02F, 0xCFEAFF, 0.9F, false, true, Facing.UPRIGHT));
        add(event, Grauwolf.MARKER, new Style(3, 3.4F, 3.4F, 0x55B4FF, 0.9F, false, true, Facing.FLAT));
        add(event, Grauwolf.BURST, new Style(14, 2, 12, 0xFF5540, 1, true, true, Facing.FLAT));
        add(event, Grauwolf.BURST_SMOKE, new Style(60, 7, 13, 0x4A3A38, 0.8F, true, false, Facing.FLAT));
        add(event, Grauwolf.GROUND_WAVE, new Style(12, 2, 13, 0xFFE0B0, 1, true, true, Facing.FLAT));
        add(event, Grauwolf.JET, new Style(8, 0.45F, 0.1F, 0xFFA838, 1, true, true, Facing.CAMERA));
        add(event, Grauwolf.DUST, new Style(30, 0.6F, 1.8F, 0x9A9084, 0.85F, true, false, Facing.CAMERA));
    }

    private static void add(RegisterParticleProvidersEvent event, Supplier<SimpleParticleType> type, Style style) {
        event.registerSpriteSet(type.get(), (SpriteSet sprites) -> (ParticleProvider<SimpleParticleType>)
                (options, level, x, y, z, vx, vy, vz) -> {
                    FxParticle particle = new FxParticle(level, x, y, z, vx, vy, vz, style);
                    particle.pickSprite(sprites);
                    return particle;
                });
    }
}
