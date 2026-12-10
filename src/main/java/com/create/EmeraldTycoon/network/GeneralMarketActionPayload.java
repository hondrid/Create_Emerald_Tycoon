package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Client -> server: tab changes and refresh requests. Buying/selling goes through GeneralMarketMenu#clicked. */
public record GeneralMarketActionPayload(
        BlockPos marketPos,
        ActionType action,
        int tabIndex
) implements CustomPacketPayload {

    public enum ActionType {
        SELECT_TAB,
        REFRESH_SYNC
    }

    public static final Type<GeneralMarketActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "general_market_action"));

    public static final StreamCodec<FriendlyByteBuf, GeneralMarketActionPayload> STREAM_CODEC =
            StreamCodec.of(GeneralMarketActionPayload::write, GeneralMarketActionPayload::read);

    private static void write(FriendlyByteBuf buf, GeneralMarketActionPayload payload) {
        buf.writeBlockPos(payload.marketPos);
        buf.writeEnum(payload.action);
        buf.writeVarInt(payload.tabIndex);
    }

    private static GeneralMarketActionPayload read(FriendlyByteBuf buf) {
        return new GeneralMarketActionPayload(buf.readBlockPos(), buf.readEnum(ActionType.class), buf.readVarInt());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(GeneralMarketActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !(player.containerMenu instanceof GeneralMarketMenu menu)
                    || !menu.getMarketPos().equals(payload.marketPos)) {
                return;
            }
            ServerLevel level = player.serverLevel();
            BlockPos pos = payload.marketPos.immutable();
            if (!level.isLoaded(pos) || player.blockPosition().distSqr(pos) > 64.0) {
                return;
            }
            if (!(level.getBlockEntity(pos) instanceof GeneralMarketBlockEntity marketBE)) {
                return;
            }

            VillageEconomy economy = marketBE.syncAndGetEconomy(level);
            boolean tabChange = payload.action == ActionType.SELECT_TAB;
            if (tabChange) {
                menu.setActiveTab(payload.tabIndex);
                menu.populateForActiveTab(level, economy);
            }

            String status = economy == null ? "No linked village."
                    : tabChange ? "" : menu.getStatusMessage();
            menu.syncToPlayer(player, economy, level, status);
        });
    }
}