package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Server -> client snapshot of everything the market screen needs to draw.
 * All prices and viewport slices are computed on the server.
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
        long sellScrollState,
        long buyScrollState,
        List<SlotItem> slotItems,
        List<SlotPrice> slotPrices,
        List<ItemQuote> sellQuotes,
        String statusMessage
) implements CustomPacketPayload {

    /** Hard cap for each list, applied on both write and read so the two sides always agree. */
    public static final int MAX_LIST_SIZE = 64;

    /** Visible item stack in a market display slot (0 .. TOTAL_MARKET_SLOTS - 1). */
    public record SlotItem(int slot, ItemStack stack, int stock) {}

    /** Buy/sell price for one market display slot (0 .. TOTAL_MARKET_SLOTS - 1). */
    public record SlotPrice(int slot, long buyPrice, long sellPrice) {}

    /** What the village would pay per unit for an item currently in the player's inventory. */
    public record ItemQuote(ItemStack stack, long sellPrice) {}

    public static final Type<GeneralMarketSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "general_market_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, GeneralMarketSyncPayload> STREAM_CODEC =
            StreamCodec.of(GeneralMarketSyncPayload::write, GeneralMarketSyncPayload::read);

    public static long packScroll(int rowOffset, int totalRows) {
        return ((long) Math.max(0, rowOffset) << 32) | (Math.max(0, totalRows) & 0xFFFFFFFFL);
    }

    public static int unpackOffset(long packed) {
        return (int) (packed >>> 32);
    }

    public static int unpackTotalRows(long packed) {
        return (int) packed;
    }

    private static void write(RegistryFriendlyByteBuf buf, GeneralMarketSyncPayload p) {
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
        buf.writeLong(p.sellScrollState);
        buf.writeLong(p.buyScrollState);

        List<SlotItem> items = capped(p.slotItems);
        buf.writeVarInt(items.size());
        for (SlotItem item : items) {
            buf.writeVarInt(item.slot());
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, item.stack());
            buf.writeVarInt(item.stock());
        }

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
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, q.stack());
            buf.writeVarLong(q.sellPrice());
        }

        buf.writeUtf(p.statusMessage != null ? p.statusMessage : "");
    }

    private static GeneralMarketSyncPayload read(RegistryFriendlyByteBuf buf) {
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
        long sellScroll = buf.readLong();
        long buyScroll = buf.readLong();

        int itemCount = Math.min(MAX_LIST_SIZE, Math.max(0, buf.readVarInt()));
        List<SlotItem> items = new ArrayList<>(itemCount);
        for (int i = 0; i < itemCount; i++) {
            items.add(new SlotItem(buf.readVarInt(), ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readVarInt()));
        }

        int slotCount = Math.min(MAX_LIST_SIZE, Math.max(0, buf.readVarInt()));
        List<SlotPrice> slots = new ArrayList<>(slotCount);
        for (int i = 0; i < slotCount; i++) {
            slots.add(new SlotPrice(buf.readVarInt(), buf.readVarLong(), buf.readVarLong()));
        }

        int quoteCount = Math.min(MAX_LIST_SIZE, Math.max(0, buf.readVarInt()));
        List<ItemQuote> quotes = new ArrayList<>(quoteCount);
        for (int i = 0; i < quoteCount; i++) {
            quotes.add(new ItemQuote(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readVarLong()));
        }

        String status = buf.readUtf();

        return new GeneralMarketSyncPayload(
                pos, tab, name, fragments, comfort, mood, blocked, villagers, beds,
                foodDem, resDem, goodsDem, bioFood, bioRes, bioGoods,
                sellScroll, buyScroll, items, slots, quotes, status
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
     * Server-side factory. A null economy produces an "unlinked market" snapshot with empty lists.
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
            long sellScrollState,
            long buyScrollState,
            List<SlotItem> slotItems,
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
                    0L, 0L, List.of(), List.of(), List.of(), safeStatus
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
                sellScrollState,
                buyScrollState,
                slotItems,
                slotPrices,
                sellQuotes,
                safeStatus
        );
    }
}