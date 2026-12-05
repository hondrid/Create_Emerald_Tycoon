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

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Server -> client snapshot of everything the market screen needs to draw.
 * All prices are computed on the server; the client never touches the database.
 */
public record GeneralMarketSyncPayload(
        BlockPos marketPos,
        int activeTab,
        String villageName,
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
        List<SlotPrice> slotPrices,
        List<ItemQuote> sellQuotes,
        String statusMessage
) implements CustomPacketPayload {

    /** Hard cap for each list, applied on both write and read so the two sides always agree. */
    public static final int MAX_LIST_SIZE = 64;

    /** Buy/sell price for one market display slot (0 .. MARKET_SLOT_COUNT - 1). */
    public record SlotPrice(int slot, long buyPrice, long sellPrice) {}

    /** What the village would pay per unit for an item currently in the player's inventory. */
    public record ItemQuote(ResourceLocation itemId, long sellPrice) {}

    public static final Type<GeneralMarketSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "general_market_sync"));

    public static final StreamCodec<FriendlyByteBuf, GeneralMarketSyncPayload> STREAM_CODEC =
            StreamCodec.of(GeneralMarketSyncPayload::write, GeneralMarketSyncPayload::read);

    private static void write(FriendlyByteBuf buf, GeneralMarketSyncPayload p) {
        buf.writeBlockPos(p.marketPos);
        buf.writeVarInt(p.activeTab);
        buf.writeUtf(p.villageName != null ? p.villageName : "");
        buf.writeLong(p.emeraldFragments);
        buf.writeFloat(p.comfortMultiplier);
        buf.writeUtf(p.moodName != null ? p.moodName : "NORMAL");
        buf.writeBoolean(p.exportsBlocked);
        buf.writeVarInt(p.villagerCount);
        buf.writeVarInt(p.bedCount);
        buf.writeFloat(p.foodDemandMult);
        buf.writeFloat(p.resourceDemandMult);
        buf.writeFloat(p.goodsDemandMult);
        buf.writeFloat(p.biomeFoodMult);
        buf.writeFloat(p.biomeResourceMult);
        buf.writeFloat(p.biomeGoodsMult);

        List<SlotPrice> slots = capped(p.slotPrices);
        buf.writeVarInt(slots.size());
        for (SlotPrice s : slots) {
            buf.writeVarInt(s.slot());
            buf.writeVarLong(s.buyPrice());
            buf.writeVarLong(s.sellPrice());
        }

        List<ItemQuote> quotes = capped(p.sellQuotes);
        buf.writeVarInt(quotes.size());
        for (ItemQuote q : quotes) {
            buf.writeResourceLocation(q.itemId());
            buf.writeVarLong(q.sellPrice());
        }

        buf.writeUtf(p.statusMessage != null ? p.statusMessage : "");
    }

    private static GeneralMarketSyncPayload read(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        int tab = buf.readVarInt();
        String name = buf.readUtf();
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

        int slotCount = Math.min(MAX_LIST_SIZE, Math.max(0, buf.readVarInt()));
        List<SlotPrice> slots = new ArrayList<>(slotCount);
        for (int i = 0; i < slotCount; i++) {
            slots.add(new SlotPrice(buf.readVarInt(), buf.readVarLong(), buf.readVarLong()));
        }

        int quoteCount = Math.min(MAX_LIST_SIZE, Math.max(0, buf.readVarInt()));
        List<ItemQuote> quotes = new ArrayList<>(quoteCount);
        for (int i = 0; i < quoteCount; i++) {
            quotes.add(new ItemQuote(buf.readResourceLocation(), buf.readVarLong()));
        }

        String status = buf.readUtf();

        return new GeneralMarketSyncPayload(
                pos, tab, name, fragments, comfort, mood, blocked, villagers, beds,
                foodDem, resDem, goodsDem, bioFood, bioRes, bioGoods,
                slots, quotes, status
        );
    }

    private static <T> List<T> capped(@Nullable List<T> list) {
        if (list == null || list.isEmpty()) {
            return List.of();
        }
        return list.size() <= MAX_LIST_SIZE ? list : list.subList(0, MAX_LIST_SIZE);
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

    /**
     * Server-side factory. A null economy produces an "unlinked market" snapshot with empty price lists.
     */
    public static GeneralMarketSyncPayload create(
            BlockPos pos,
            int activeTab,
            String villageName,
            @Nullable VillageEconomy economy,
            @Nullable MarketCategory.BiomeMultipliers biomeMults,
            float foodDemand,
            float resourceDemand,
            float goodsDemand,
            List<SlotPrice> slotPrices,
            List<ItemQuote> sellQuotes,
            String status
    ) {
        float bioFood = biomeMults != null ? biomeMults.foodScarcity() : 1.0f;
        float bioRes = biomeMults != null ? biomeMults.resourceScarcity() : 1.0f;
        float bioGoods = biomeMults != null ? biomeMults.goodsScarcity() : 1.0f;
        String safeStatus = status != null ? status : "";

        if (economy == null) {
            return new GeneralMarketSyncPayload(
                    pos, activeTab, villageName, 0L, 1.0f, "NORMAL", false, 0, 0,
                    1.0f, 1.0f, 1.0f, bioFood, bioRes, bioGoods,
                    List.of(), List.of(), safeStatus
            );
        }

        return new GeneralMarketSyncPayload(
                pos,
                activeTab,
                villageName,
                economy.getEmeraldFragments(),
                economy.getComfortMultiplier(),
                economy.getMoodState().name(),
                economy.areExportsBlocked(),
                economy.getVillagerCount(),
                economy.getBedCount(),
                foodDemand,
                resourceDemand,
                goodsDemand,
                bioFood,
                bioRes,
                bioGoods,
                slotPrices,
                sellQuotes,
                safeStatus
        );
    }
}