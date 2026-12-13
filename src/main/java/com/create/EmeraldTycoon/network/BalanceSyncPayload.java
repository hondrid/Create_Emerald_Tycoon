package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record BalanceSyncPayload(
        BlockPos targetPos,
        long emeraldFragments,
        boolean linkedToVillage
) implements CustomPacketPayload {

    public static final Type<BalanceSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "balance_sync"));

    public static final StreamCodec<FriendlyByteBuf, BalanceSyncPayload> STREAM_CODEC =
            StreamCodec.of(BalanceSyncPayload::write, BalanceSyncPayload::read);

    private static void write(FriendlyByteBuf buf, BalanceSyncPayload payload) {
        buf.writeBlockPos(payload.targetPos);
        buf.writeLong(payload.emeraldFragments);
        buf.writeBoolean(payload.linkedToVillage);
    }

    private static BalanceSyncPayload read(FriendlyByteBuf buf) {
        return new BalanceSyncPayload(buf.readBlockPos(), buf.readLong(), buf.readBoolean());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(BalanceSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof com.create.EmeraldTycoon.menu.DenominationsMenu menu) {
                if (menu.getBlockPos().equals(payload.targetPos)) {
                    menu.updateClientBalance(payload.emeraldFragments, payload.linkedToVillage);
                }
            }
            if (context.player() != null && context.player().containerMenu instanceof com.create.EmeraldTycoon.menu.ExportBlockMenu export
                    && export.getBlockPos().equals(payload.targetPos)) {
                export.setBankFragments(payload.emeraldFragments);
            }
        });
    }
}