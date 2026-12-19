package com.grauwolf.client;


import com.grauwolf.Grauwolf;
import com.grauwolf.GrauwolfEntity;
import com.grauwolf.PilotPayload;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.CalculateDetachedCameraDistanceEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Grauwolf.MODID, value = Dist.CLIENT)
public class GrauwolfControls {
    static final KeyMapping DISMOUNT = new KeyMapping("key.grauwolf.dismount", InputConstants.KEY_LALT,
            "key.categories.grauwolf");
    private static boolean riding;
    private static boolean sneaking;

    @SubscribeEvent
    public static void tick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getVehicle() instanceof GrauwolfEntity mech) {
            mech.dashInput = mc.options.keySprint.isDown();
            mech.jumpInput = mc.options.keyJump.isDown();
            while (DISMOUNT.consumeClick()) PacketDistributor.sendToServer(new PilotPayload(PilotPayload.DISMOUNT));
            boolean sneak = mc.options.keyShift.isDown();
            if (sneak != sneaking || !riding) {
                sneaking = sneak;
                PacketDistributor.sendToServer(new PilotPayload(sneak ? PilotPayload.SNEAK_ON : PilotPayload.SNEAK_OFF));
            }
            // バニラの「Shiftで降りる」表示を差し替える
            if (!riding) mc.gui.setOverlayMessage(Component.translatable("message.grauwolf.dismount",
                    DISMOUNT.getTranslatedKeyMessage()), false);
            riding = true;
        } else {
            riding = false;
            while (DISMOUNT.consumeClick()) { }
        }
    }

    @SubscribeEvent
    public static void camera(CalculateDetachedCameraDistanceEvent event) {
        if (event.getCamera().getEntity().getVehicle() instanceof GrauwolfEntity) event.setDistance(18);
    }
}
