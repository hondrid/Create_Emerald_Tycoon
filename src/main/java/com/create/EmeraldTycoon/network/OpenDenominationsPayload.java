package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.menu.DenominationsMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record OpenDenominationsPayload(BlockPos marketPos) implements CustomPacketPayload {

    public static final Type<OpenDenominationsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "open_denominations"));

    public static final StreamCodec<FriendlyByteBuf, OpenDenominationsPayload> STREAM_CODEC =
            StreamCodec.of(OpenDenominationsPayload::write, OpenDenominationsPayload::read);

    private static void write(FriendlyByteBuf buf, OpenDenominationsPayload payload) {
        buf.writeBlockPos(payload.marketPos != null ? payload.marketPos : BlockPos.ZERO);
    }

    private static OpenDenominationsPayload read(FriendlyByteBuf buf) {
        return new OpenDenominationsPayload(buf.readBlockPos());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleOnServer(OpenDenominationsPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer serverPlayer)) {
                return;
            }
            BlockPos pos = payload.marketPos();
            if (pos == null || serverPlayer.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 64.0) {
                return;
            }

            serverPlayer.openMenu(
                    new SimpleMenuProvider(
                            (containerId, playerInv, ignoredPlayer) -> new DenominationsMenu(containerId, playerInv, pos),
                            Component.literal("Emerald Denominations")
                    ),
                    buf -> buf.writeBlockPos(pos)
            );
        });
    }
}