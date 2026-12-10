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
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record OpenDenominationsPayload(BlockPos marketPos) implements CustomPacketPayload {

    public static final Type<OpenDenominationsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "open_denominations"));

    public static final StreamCodec<FriendlyByteBuf, OpenDenominationsPayload> STREAM_CODEC =
            StreamCodec.of(OpenDenominationsPayload::write, OpenDenominationsPayload::read);

    private static void write(FriendlyByteBuf buf, OpenDenominationsPayload payload) {
        buf.writeBlockPos(payload.marketPos);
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
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            BlockPos pos = payload.marketPos().immutable();
            if (player.blockPosition().distSqr(pos) > 64.0) {
                return;
            }

            player.openMenu(
                    new SimpleMenuProvider(
                            (containerId, inv, ignored) -> new DenominationsMenu(containerId, inv, pos),
                            Component.literal("Emerald Denominations")
                    ),
                    buf -> buf.writeBlockPos(pos)
            );

            // Sync AFTER openMenu, so the client's menu exists when the balance arrives
            if (player.containerMenu instanceof DenominationsMenu menu) {
                EmeraldBankTarget target = EmeraldBankTarget.resolve(player.serverLevel(), pos);
                if (target != null) {
                    menu.syncBalanceToPlayer(player, target.getFragments(), target.isLinkedToVillage());
                }
            }
        });
    }
}