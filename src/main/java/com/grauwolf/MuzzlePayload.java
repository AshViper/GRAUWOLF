package com.grauwolf;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.joml.Vector3f;

/** 銃口と操縦者の目の位置（機体の位置からの相対）。描画しないと分からないのでクライアントから送る。 */
public record MuzzlePayload(Vector3f offset, Vector3f eye, boolean left) implements CustomPacketPayload {
    public static final Type<MuzzlePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Grauwolf.MODID, "muzzle"));
    public static final StreamCodec<ByteBuf, MuzzlePayload> CODEC =
            StreamCodec.composite(
            ByteBufCodecs.VECTOR3F, MuzzlePayload::offset, ByteBufCodecs.VECTOR3F, MuzzlePayload::eye,
            ByteBufCodecs.BOOL, MuzzlePayload::left, MuzzlePayload::new);

    @Override
    public Type<MuzzlePayload> type() {
        return TYPE;
    }

    static void handle(MuzzlePayload payload, IPayloadContext context) {
        // 届かないほど遠い値は捨てる（NaN もここで落ちる）
        if (context.player().getVehicle() instanceof GrauwolfEntity mech && payload.offset.length() < 16 && payload.eye.length() < 16) {
            if (payload.left) mech.leftMuzzle = new Vec3(payload.offset);
            else mech.muzzle = new Vec3(payload.offset);
            mech.muzzleEye = new Vec3(payload.eye);
        }
    }
}
