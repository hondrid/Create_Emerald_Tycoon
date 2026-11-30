package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.EmeraldBankTarget;
import com.create.EmeraldTycoon.menu.DenominationsMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record OpenDenominationsPayload(BlockPos targetPos) implements CustomPacketPayload {

    public static final Type<OpenDenominationsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "open_denominations"));

    public static final StreamCodec<FriendlyByteBuf, OpenDenominationsPayload> STREAM_CODEC =
            StreamCodec.of(OpenDenominationsPayload::write, OpenDenominationsPayload::read);

    private static void write(FriendlyByteBuf buf, OpenDenominationsPayload payload) {
        buf.writeBlockPos(payload.targetPos);
    }

    private static OpenDenominationsPayload read(FriendlyByteBuf buf) {
        return new OpenDenominationsPayload(buf.readBlockPos());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(OpenDenominationsPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!(player.level() instanceof ServerLevel serverLevel)) {
                return;
            }
            BlockPos pos = payload.targetPos.immutable();
            if (!serverLevel.isLoaded(pos) || player.blockPosition().distSqr(pos) > 64.0) {
                return;
            }

            EmeraldBankTarget target = EmeraldBankTarget.resolve(serverLevel, pos);
            long initialFragments = target != null ? target.getFragments() : 0L;
            boolean linked = target != null && target.isLinkedToVillage();

            player.openMenu(
                    new SimpleMenuProvider(
                            (containerId, playerInv, p) ->
                                    new DenominationsMenu(containerId, playerInv, pos, initialFragments, linked),
                            Component.literal("Emerald Denominations")
                    ),
                    buf -> {
                        buf.writeBlockPos(pos);
                        buf.writeLong(initialFragments);
                        buf.writeBoolean(linked);
                    }
            );
        });
    }
}