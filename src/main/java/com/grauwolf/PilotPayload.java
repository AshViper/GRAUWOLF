package com.grauwolf;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** 操縦者のキー操作をサーバーへ伝える。 */
public record PilotPayload(int action) implements CustomPacketPayload {
    public static final int DISMOUNT = 0;
    public static final int SNEAK_ON = 1;
    public static final int SNEAK_OFF = 2;
    public static final int PUNCH = 3;
    public static final int TRIGGER_ON = 4;
    public static final int TRIGGER_OFF = 5;
    public static final int AIM_ON = 6;
    public static final int AIM_OFF = 7;
    public static final int RELOAD = 8;
    public static final int FREE_ON = 9;
    public static final int FREE_OFF = 10;
    public static final int ZOOM = 11;
    public static final Type<PilotPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Grauwolf.MODID, "pilot"));
    public static final StreamCodec<ByteBuf, PilotPayload> CODEC =
            ByteBufCodecs.VAR_INT.map(PilotPayload::new, PilotPayload::action);

    @Override
    public Type<PilotPayload> type() {
        return TYPE;
    }

    static void handle(PilotPayload payload, IPayloadContext context) {
        if (!(context.player().getVehicle() instanceof GrauwolfEntity mech)) return;
        if (payload.action == DISMOUNT) mech.dismountPilot();
        else if (payload.action == PUNCH) mech.punch();
        else if (payload.action == TRIGGER_ON || payload.action == TRIGGER_OFF) mech.setTrigger(payload.action == TRIGGER_ON);
        else if (payload.action == AIM_ON || payload.action == AIM_OFF) mech.setAiming(payload.action == AIM_ON);
        else if (payload.action == RELOAD) mech.reloadGun();
        else if (payload.action == ZOOM) MechGun.zoom(mech);
        else if (payload.action == FREE_ON || payload.action == FREE_OFF) mech.freeLook = payload.action == FREE_ON;
        else mech.setSneaking(payload.action == SNEAK_ON);
    }
}
