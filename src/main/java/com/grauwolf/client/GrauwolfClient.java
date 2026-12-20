package com.grauwolf.client;

import com.grauwolf.Grauwolf;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;

@EventBusSubscriber(modid = Grauwolf.MODID, value = Dist.CLIENT)
public class GrauwolfClient {
    @SubscribeEvent
    public static void keys(RegisterKeyMappingsEvent event) {
        event.register(GrauwolfControls.DISMOUNT);
        event.register(GrauwolfControls.RELOAD);
        event.register(GrauwolfControls.ZOOM);
        event.register(GrauwolfControls.OPERATE);
    }

    // モデルの全高は 123.6px（7.73 ブロック）。設定値の 8.4m に合わせる
    private static final float SCALE = 8.4F * 16 / 123.6F;

    @SubscribeEvent
    public static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(Grauwolf.K7.get(), context -> new GrauwolfRenderer(context).withScale(SCALE));
    }
}
