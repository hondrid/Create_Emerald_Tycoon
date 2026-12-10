package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.Map;

/**
 * Client -> server scroll update for either the Selling (false) or Buying (true)
 * 9x2 viewport inside GeneralMarketMenu.
 */
public record MarketScrollPayload(
        BlockPos marketPos,
        boolean buyingGrid,
        int rowOffset
) implements CustomPacketPayload {

    public static final Type<MarketScrollPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "market_scroll"));

    public static final StreamCodec<FriendlyByteBuf, MarketScrollPayload> STREAM_CODEC =
            StreamCodec.of(MarketScrollPayload::write, MarketScrollPayload::read);

    private static void write(FriendlyByteBuf buf, MarketScrollPayload payload) {
        buf.writeBlockPos(payload.marketPos != null ? payload.marketPos : BlockPos.ZERO);
        buf.writeBoolean(payload.buyingGrid);
        buf.writeVarInt(Math.max(0, payload.rowOffset));
    }

    private static MarketScrollPayload read(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        boolean buying = buf.readBoolean();
        int row = buf.readVarInt();
        return new MarketScrollPayload(pos, buying, row);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(MarketScrollPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!(player.containerMenu instanceof GeneralMarketMenu menu) || !menu.getMarketPos().equals(payload.marketPos)) {
                return;
            }
            if (!(player.level() instanceof ServerLevel serverLevel)) {
                return;
            }

            BlockPos pos = payload.marketPos.immutable();
            if (!serverLevel.isLoaded(pos) || player.blockPosition().distSqr(pos) > 64.0) {
                return;
            }

            menu.setScrollRowOffset(payload.buyingGrid, payload.rowOffset);

            VillageEconomy economy = null;
            if (serverLevel.getBlockEntity(pos) instanceof GeneralMarketBlockEntity marketBE) {
                economy = marketBE.syncAndGetEconomy(serverLevel);
            }

            Map<VillagerProfession, Integer> census = economy != null
                    ? VillageMarketUpdater.scanVillageCensus(serverLevel, pos)
                    : Map.of();
            MarketCategory.BiomeMultipliers biomeMults = BiomePriceManager.resolve(serverLevel.getBiome(pos));
            menu.syncToPlayer(player, economy, census, biomeMults, menu.getStatusMessage());
        });
    }
}