package com.grauwolf.client;

import com.grauwolf.Grauwolf;
import com.grauwolf.GrauwolfEntity;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Grauwolf.MODID, value = Dist.CLIENT)
public class GrauwolfControls {
    @SubscribeEvent
    public static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getVehicle() instanceof GrauwolfEntity mech) {
            mech.dashInput = mc.options.keySprint.isDown();
            mech.jumpInput = mc.options.keyJump.isDown();
        }
    }

    @SubscribeEvent
    public static void camera(CalculateDetachedCameraDistanceEvent event) {
        if (event.getCamera().getEntity().getVehicle() instanceof GrauwolfEntity) event.setDistance(18);
    }
}
