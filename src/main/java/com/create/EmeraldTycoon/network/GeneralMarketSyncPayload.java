package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;

public record GeneralMarketSyncPayload(
        BlockPos marketPos,
        int activeTab,
        long emeraldFragments,
        float comfortMultiplier,
        String moodName,
        boolean exportsBlocked,
        int villagerCount,
        int bedCount,
        float foodDemandMult,
        float resourceDemandMult,
        float goodsDemandMult,
        float biomeFoodMult,
        float biomeResourceMult,
        float biomeGoodsMult,
        List<StockEntry> stockEntries,
        String statusMessage
) implements CustomPacketPayload {

    public record StockEntry(
            ResourceLocation itemId,
            int count,
            long unitBuyPrice,
            long unitSellPrice
    ) {
        public void write(FriendlyByteBuf buf) {
            buf.writeResourceLocation(itemId);
            buf.writeVarInt(count);
            buf.writeVarLong(unitBuyPrice);
            buf.writeVarLong(unitSellPrice);
        }

        public static StockEntry read(FriendlyByteBuf buf) {
            return new StockEntry(
                    buf.readResourceLocation(),
                    buf.readVarInt(),
                    buf.readVarLong(),
                    buf.readVarLong()
            );
        }
    }

    public static final Type<GeneralMarketSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "general_market_sync"));

    public static final StreamCodec<FriendlyByteBuf, GeneralMarketSyncPayload> STREAM_CODEC =
            StreamCodec.of(GeneralMarketSyncPayload::write, GeneralMarketSyncPayload::read);

    private static void write(FriendlyByteBuf buf, GeneralMarketSyncPayload payload) {
        buf.writeBlockPos(payload.marketPos);
        buf.writeVarInt(payload.activeTab);
        buf.writeLong(payload.emeraldFragments);
        buf.writeFloat(payload.comfortMultiplier);
        buf.writeUtf(payload.moodName != null ? payload.moodName : "NORMAL");
        buf.writeBoolean(payload.exportsBlocked);
        buf.writeVarInt(payload.villagerCount);
        buf.writeVarInt(payload.bedCount);
        buf.writeFloat(payload.foodDemandMult);
        buf.writeFloat(payload.resourceDemandMult);
        buf.writeFloat(payload.goodsDemandMult);
        buf.writeFloat(payload.biomeFoodMult);
        buf.writeFloat(payload.biomeResourceMult);
        buf.writeFloat(payload.biomeGoodsMult);

        List<StockEntry> safeEntries = payload.stockEntries != null ? payload.stockEntries : List.of();
        buf.writeVarInt(safeEntries.size());
        for (StockEntry entry : safeEntries) {
            entry.write(buf);
        }
        buf.writeUtf(payload.statusMessage != null ? payload.statusMessage : "");
    }

    private static GeneralMarketSyncPayload read(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        int tab = buf.readVarInt();
        long fragments = buf.readLong();
        float comfort = buf.readFloat();
        String mood = buf.readUtf();
        boolean blocked = buf.readBoolean();
        int villagers = buf.readVarInt();
        int beds = buf.readVarInt();
        float foodDem = buf.readFloat();
        float resDem = buf.readFloat();
        float goodsDem = buf.readFloat();
        float bioFood = buf.readFloat();
        float bioRes = buf.readFloat();
        float bioGoods = buf.readFloat();

        int size = Math.max(0, buf.readVarInt());
        List<StockEntry> entries = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            entries.add(StockEntry.read(buf));
        }
        String status = buf.readUtf();

        return new GeneralMarketSyncPayload(
                pos, tab, fragments, comfort, mood, blocked, villagers, beds,
                foodDem, resDem, goodsDem, bioFood, bioRes, bioGoods, entries, status
        );
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(GeneralMarketSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof GeneralMarketMenu menu) {
                if (menu.getMarketPos().equals(payload.marketPos)) {
                    menu.applyClientSync(payload);
                }
            }
        });
    }

    public static GeneralMarketSyncPayload fromEconomy(
            BlockPos pos,
            int activeTab,
            VillageEconomy economy,
            MarketCategory.BiomeMultipliers biomeMults,
            float foodDemand,
            float resourceDemand,
            float goodsDemand,
            String status
    ) {
        return fromEconomy(
                pos, activeTab, economy, biomeMults,
                foodDemand, resourceDemand, goodsDemand,
                GeneralMarketMenu.MARKET_SLOT_COUNT,
                id -> 6L,
                buy -> Math.max(1L, (buy * 3L) / 4L),
                status
        );
    }

    public static GeneralMarketSyncPayload fromEconomy(
            BlockPos pos,
            int activeTab,
            VillageEconomy economy,
            MarketCategory.BiomeMultipliers biomeMults,
            float foodDemand,
            float resourceDemand,
            float goodsDemand,
            int maxEntries,
            ToLongFunction<ResourceLocation> buyPriceLookup,
            ToLongFunction<Long> sellPriceLookup,
            String status
    ) {
        List<StockEntry> entries = new ArrayList<>();
        if (economy != null) {
            economy.getAllItemStock().entrySet().stream()
                    .filter(e -> e.getValue() != null && e.getValue() > 0)
                    .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                    .limit(Math.max(1, maxEntries))
                    .forEach(e -> {
                        long buy = Math.max(1L, buyPriceLookup.applyAsLong(e.getKey()));
                        long sell = Math.max(1L, sellPriceLookup.applyAsLong(buy));
                        entries.add(new StockEntry(e.getKey(), e.getValue(), buy, sell));
                    });

            return new GeneralMarketSyncPayload(
                    pos,
                    activeTab,
                    economy.getEmeraldFragments(),
                    economy.getComfortMultiplier(),
                    economy.getMoodState().name(),
                    economy.areExportsBlocked(),
                    economy.getVillagerCount(),
                    economy.getBedCount(),
                    foodDemand,
                    resourceDemand,
                    goodsDemand,
                    biomeMults != null ? biomeMults.foodScarcity() : 1.0f,
                    biomeMults != null ? biomeMults.resourceScarcity() : 1.0f,
                    biomeMults != null ? biomeMults.goodsScarcity() : 1.0f,
                    entries,
                    status != null ? status : ""
            );
        }

        return new GeneralMarketSyncPayload(
                pos, activeTab, 0L, 1.0f, "NORMAL", false, 0, 0,
                1.0f, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f, entries, status != null ? status : ""
        );
    }
}