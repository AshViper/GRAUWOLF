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
        if (payload.action == DISMOUNT) mech.dismountPilot(context.player());
        else mech.setSneaking(payload.action == SNEAK_ON);
    }
}
