package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.CurrencyMath;
import com.create.EmeraldTycoon.economy.EmeraldDenomination;
import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.ItemKey;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.MarketPricingEngine;
import com.create.EmeraldTycoon.economy.PriceCatalog;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.economy.VillageNeeds;
import com.create.EmeraldTycoon.network.GeneralMarketSyncPayload;
import com.create.EmeraldTycoon.network.GeneralMarketSyncPayload.SlotPrice;
import com.create.EmeraldTycoon.registry.ModBlocks;
import com.create.EmeraldTycoon.registry.ModItems;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class GeneralMarketMenu extends AbstractContainerMenu {

    // 3-Tab indices: Market, Stats, Denom (Trades moved to ManagementMenu)
    public static final int TAB_MARKET = 0;
    public static final int TAB_STATS = 1;
    public static final int TAB_DENOM = 2;

    public static final int GRID_COLS = 9;
    public static final int GRID_ROWS = 2;
    public static final int GRID_SLOT_COUNT = GRID_COLS * GRID_ROWS; // 18 per operation inventory
    public static final int TOTAL_MARKET_SLOTS = GRID_SLOT_COUNT * 2; // 0..17 Selling, 18..35 Buying

    // Shared layout coordinates with GeneralMarketScreen
    public static final int SELLING_GRID_X = 12;
    public static final int SELLING_GRID_Y = 48;
    public static final int BUYING_GRID_X = 12;
    public static final int BUYING_GRID_Y = 98;
    public static final int PLAYER_INV_X = 12;
    public static final int PLAYER_INV_Y = 148;
    public static final int PLAYER_HOTBAR_Y = 206;

    private static final int MAX_QUOTES = 64;

    private record MarketEntry(ItemStack stack, int stock, long unitPrice) {
        private ResourceLocation itemId() {
            return BuiltInRegistries.ITEM.getKey(stack.getItem());
        }
    }

    private final BlockPos marketPos;
    private final Container sellingContainer;
    private final Container buyingContainer;

    private final List<MarketEntry> sellingCatalog = new ArrayList<>();
    private final List<MarketEntry> buyingCatalog = new ArrayList<>();

    // Maps visible viewport index (0..17) -> unit price in fragments & exact DB stock count
    private final Map<Integer, Long> sellingUnitPrices = new LinkedHashMap<>();
    public final Map<Integer, Integer> sellingDbStocks = new LinkedHashMap<>();
    private final Map<Integer, Long> buyingUnitPrices = new LinkedHashMap<>();
    private final Map<Integer, Integer> buyingDbStocks = new LinkedHashMap<>();
    private final Map<ItemKey, Long> sellQuotes = new HashMap<>();

    private int activeTab = TAB_MARKET;
    private boolean marketSlotsActive = true;
    private boolean playerSlotsActive = true;

    private int sellRowOffset = 0;
    private int buyRowOffset = 0;
    private int sellTotalRows = 0;
    private int buyTotalRows = 0;

    // Cached village state for UI & sync
    private long villageFragments = 0L;
    private float comfortMultiplier = 1.0f;
    private String moodName = "NORMAL";
    private boolean exportsBlocked = false;
    private int villagerCount = 0;
    private int bedCount = 0;
    private float foodDemandMult = 1.0f;
    private float resourceDemandMult = 1.0f;
    private float goodsDemandMult = 1.0f;
    private float biomeFoodMult = 1.0f;
    private float biomeResourceMult = 1.0f;
    private float biomeGoodsMult = 1.0f;
    private String statusMessage = "";
    private String villageName = "";

    static ArrayList<Item> Denoms = new ArrayList<Item>();
    
    public GeneralMarketMenu(int containerId, Inventory playerInventory, BlockPos marketPos) {
        this(
                containerId,
                playerInventory,
                marketPos,
                new SimpleContainer(GRID_SLOT_COUNT),
                new SimpleContainer(GRID_SLOT_COUNT)
        );
    }

    public GeneralMarketMenu(int containerId, Inventory playerInventory, FriendlyByteBuf extraData) {
        this(
                containerId,
                playerInventory,
                extraData.readBlockPos(),
                new SimpleContainer(GRID_SLOT_COUNT),
                new SimpleContainer(GRID_SLOT_COUNT)
        );
    }

    private GeneralMarketMenu(
            int containerId,
            Inventory playerInventory,
            BlockPos marketPos,
            Container sellingContainer,
            Container buyingContainer
    ) {
        super(ModMenuTypes.GENERAL_MARKET_MENU.get(), containerId);
        this.marketPos = marketPos;
        this.sellingContainer = sellingContainer;
        this.buyingContainer = buyingContainer;

        checkContainerSize(sellingContainer, GRID_SLOT_COUNT);
        checkContainerSize(buyingContainer, GRID_SLOT_COUNT);
        sellingContainer.startOpen(playerInventory.player);
        buyingContainer.startOpen(playerInventory.player);
        
        for(EmeraldDenomination Denom : EmeraldDenomination.values())
        {
        	Denoms.add(Denom.resolveItem());
        }

        // 0 .. 17 : Village Selling viewport (player buys/withdraws from village stock)
        for (int row = 0; row < GRID_ROWS; row++) {
            for (int col = 0; col < GRID_COLS; col++) {
                int index = col + row * GRID_COLS;
                int x = SELLING_GRID_X + col * 18;
                int y = SELLING_GRID_Y + row * 18;
                this.addSlot(new MarketDisplaySlot(this, sellingContainer, index, x, y));
            }
        }

        // 18 .. 35 : Village Buying viewport (village demands/buys items from player)
        for (int row = 0; row < GRID_ROWS; row++) {
            for (int col = 0; col < GRID_COLS; col++) {
                int index = col + row * GRID_COLS;
                int x = BUYING_GRID_X + col * 18;
                int y = BUYING_GRID_Y + row * 18;
                this.addSlot(new MarketDisplaySlot(this, buyingContainer, index, x, y));
            }
        }

        // 36 .. 62 : Player main inventory (3x9)
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                int invIndex = col + row * 9 + 9;
                int x = PLAYER_INV_X + col * 18;
                int y = PLAYER_INV_Y + row * 18;
                this.addSlot(new Slot(playerInventory, invIndex, x, y));
            }
        }

        // 63 .. 71 : Player hotbar (1x9)
        for (int col = 0; col < 9; col++) {
            int x = PLAYER_INV_X + col * 18;
            int y = PLAYER_HOTBAR_Y;
            this.addSlot(new Slot(playerInventory, col, x, y));
        }
    }

    public BlockPos getMarketPos() {
        return marketPos;
    }

    public int getActiveTab() {
        return activeTab;
    }

    public void setMarketSlotsActive(boolean active) {
        this.marketSlotsActive = active;
    }

    public boolean isMarketSlotsActive() {
        return this.marketSlotsActive;
    }

    public int getSellRowOffset() {
        return sellRowOffset;
    }

    public int getBuyRowOffset() {
        return buyRowOffset;
    }

    public int getSellTotalRows() {
        return sellTotalRows;
    }

    public int getBuyTotalRows() {
        return buyTotalRows;
    }

    public long getSellingUnitPrice(int viewportSlot) {
        return sellingUnitPrices.getOrDefault(viewportSlot, 0L);
    }

    public int getSellingDbStock(int viewportSlot) {
        return sellingDbStocks.getOrDefault(viewportSlot, 0);
    }

    public long getBuyingUnitPrice(int buyingViewportSlot) {
        return buyingUnitPrices.getOrDefault(buyingViewportSlot, 0L);
    }

    public int getBuyingDbStock(int buyingViewportSlot) {
        return buyingDbStocks.getOrDefault(buyingViewportSlot, 0);
    }

    public long getSellQuote(ItemStack stack) {
        return sellQuotes.getOrDefault(ItemKey.of(stack), 0L);
    }

    public String getVillageName() {
        return villageName;
    }

    public String getMoodName() {
        return moodName;
    }

    public boolean isExportsBlocked() {
        return exportsBlocked;
    }

    public float getComfortMultiplier() {
        return comfortMultiplier;
    }

    public int getVillagerCount() {
        return villagerCount;
    }

    public int getBedCount() {
        return bedCount;
    }

    public long getVillageFragments() {
        return villageFragments;
    }

    public float getFoodDemandMult() {
        return foodDemandMult;
    }

    public float getResourceDemandMult() {
        return resourceDemandMult;
    }

    public float getGoodsDemandMult() {
        return goodsDemandMult;
    }

    public float getBiomeFoodMult() {
        return biomeFoodMult;
    }

    public float getBiomeResourceMult() {
        return biomeResourceMult;
    }

    public float getBiomeGoodsMult() {
        return biomeGoodsMult;
    }

    public String getStatusMessage() {
        return statusMessage;
    }

    public void setScrollRowOffset(boolean buyingGrid, int requestedRowOffset) {
        if (buyingGrid) {
            int maxOffset = Math.max(0, this.buyTotalRows - GRID_ROWS);
            this.buyRowOffset = Mth.clamp(requestedRowOffset, 0, maxOffset);
            applyViewportSlice(buyingContainer, buyingCatalog, this.buyRowOffset, buyingUnitPrices, buyingDbStocks);
        } else {
            int maxOffset = Math.max(0, this.sellTotalRows - GRID_ROWS);
            this.sellRowOffset = Mth.clamp(requestedRowOffset, 0, maxOffset);
            applyViewportSlice(sellingContainer, sellingCatalog, this.sellRowOffset, sellingUnitPrices, sellingDbStocks);
        }
    }

    public void populateVillageGoods(ServerLevel level, @Nullable VillageEconomy economy) {
        sellingCatalog.clear();
        buyingCatalog.clear();
        sellingContainer.clearContent();
        buyingContainer.clearContent();
        sellingUnitPrices.clear();
        sellingDbStocks.clear();
        buyingUnitPrices.clear();
        buyingDbStocks.clear();

        if (economy == null) {
            this.sellTotalRows = 0;
            this.buyTotalRows = 0;
            this.sellRowOffset = 0;
            this.buyRowOffset = 0;
            return;
        }

        MarketCategory.BiomeMultipliers biome = BiomePriceManager.resolve(level.getBiome(marketPos));
        Map<VillagerProfession, Integer> census = VillageMarketUpdater.scanVillageCensus(level, marketPos);
        int villagers = Math.max(1, economy.getVillagerCount());

        // 1. Village Selling catalog: everything in stock, each data variant on its own slot
        for (Map.Entry<ResourceLocation, Integer> e : economy.getAllItemStock().entrySet()) {
            Item item = BuiltInRegistries.ITEM.get(e.getKey());
            addSellingEntry(economy, new ItemStack(item), e.getValue(), biome, census);
        }
        for (Map.Entry<ItemKey, Integer> e : economy.getVariantStock().entrySet()) {
            addSellingEntry(economy, e.getKey().toStack(1), e.getValue(), biome, census);
        }
        sellingCatalog.sort(Comparator
                .comparingInt(MarketEntry::stock).reversed()
                .thenComparing(MarketEntry::itemId)
                .thenComparingInt(entry -> ItemStack.hashItemAndComponents(entry.stack())));

        // 2. Village Buying catalog: items the village wants to purchase, ordered by lowest stock ratio (highest demand)
        List<MarketEntry> demandCandidates = new ArrayList<>();
        var buyable = new java.util.LinkedHashSet<>(economy.getNeedTargets().keySet());
        buyable.addAll(economy.getAllItemStock().keySet());   // wanted items show even at zero stock
        for (ResourceLocation id : buyable) {
            Item item = BuiltInRegistries.ITEM.get(id);
            if (item == Items.AIR || isPureEmeraldCurrency(item)) continue;
            ItemStack sample = new ItemStack(item);
            long inputPrice = MarketPricingEngine.calculateInputPriceFragments(economy, sample, biome, census);
            demandCandidates.add(new MarketEntry(sample, economy.getItemStock(id), inputPrice));
        }
        demandCandidates.sort(Comparator
                .comparingDouble((MarketEntry entry) -> economy.getNeedTarget(entry.itemId()) > 0
                        ? entry.stock() / (double) economy.getNeedTarget(entry.itemId())
                        : Double.MAX_VALUE)
                .thenComparing(Comparator.comparingLong(MarketEntry::unitPrice).reversed())
                .thenComparing(entry -> entry.itemId().toString()));
        buyingCatalog.addAll(demandCandidates);

        this.sellTotalRows = (int) Math.ceil(sellingCatalog.size() / (double) GRID_COLS);
        this.buyTotalRows = (int) Math.ceil(buyingCatalog.size() / (double) GRID_COLS);
        this.sellRowOffset = Mth.clamp(this.sellRowOffset, 0, Math.max(0, this.sellTotalRows - GRID_ROWS));
        this.buyRowOffset = Mth.clamp(this.buyRowOffset, 0, Math.max(0, this.buyTotalRows - GRID_ROWS));

        applyViewportSlice(sellingContainer, sellingCatalog, this.sellRowOffset, sellingUnitPrices, sellingDbStocks);
        applyViewportSlice(buyingContainer, buyingCatalog, this.buyRowOffset, buyingUnitPrices, buyingDbStocks);

        this.villageName = "Village #" + economy.getVillageId().toString().substring(0, 8);
        this.moodName = economy.getMoodState().name();
        this.exportsBlocked = economy.areExportsBlocked();
        this.comfortMultiplier = economy.getComfortMultiplier();
        this.villagerCount = villagers;
        this.bedCount = economy.getBedCount();
        this.villageFragments = economy.getEmeraldFragments();

        sellingContainer.setChanged();
        buyingContainer.setChanged();
    }

    private void addSellingEntry(
            VillageEconomy economy,
            ItemStack stack,
            int stock,
            MarketCategory.BiomeMultipliers biome,
            Map<VillagerProfession, Integer> census
    ) {
        if (stock <= 0 || stack.isEmpty() || isPureEmeraldCurrency(stack.getItem())) return;
        long exportPrice = MarketPricingEngine.calculateExportPriceFragments(economy, stack, biome, census);
        sellingCatalog.add(new MarketEntry(stack, stock, exportPrice));
    }

    private void applyViewportSlice(
            Container targetContainer,
            List<MarketEntry> source,
            int rowOffset,
            Map<Integer, Long> priceMap,
            Map<Integer, Integer> stockMap
    ) {
        targetContainer.clearContent();
        priceMap.clear();
        stockMap.clear();

        int startIdx = rowOffset * GRID_COLS;
        for (int i = 0; i < GRID_SLOT_COUNT; i++) {
            int dataIdx = startIdx + i;
            if (dataIdx >= source.size()) break;
            MarketEntry entry = source.get(dataIdx);
            int stackCount = entry.stock() > 0 ? Math.min(entry.stack().getMaxStackSize(), entry.stock()) : 1;
            targetContainer.setItem(i, entry.stack().copyWithCount(stackCount));
            priceMap.put(i, entry.unitPrice());
            stockMap.put(i, entry.stock());
        }
        targetContainer.setChanged();
    }

    @Override
    public void clicked(int slotId, int dragType, ClickType clickType, Player player) {
        if (slotId >= 0 && slotId < GRID_SLOT_COUNT) {
            if (player.level().isClientSide || !isTradeClick(clickType)) {
                return;
            }
            if (player instanceof ServerPlayer serverPlayer && serverPlayer.level() instanceof ServerLevel serverLevel) {
                int qty = (clickType == ClickType.QUICK_MOVE) ? 8 : 1;
                buyFromSellingSlot(serverLevel, serverPlayer, slotId, qty);
            }
            return;
        }
        if (slotId >= GRID_SLOT_COUNT && slotId < TOTAL_MARKET_SLOTS) {
            if (player.level().isClientSide || !isTradeClick(clickType)) {
                return;
            }
            if (player instanceof ServerPlayer serverPlayer && serverPlayer.level() instanceof ServerLevel serverLevel) {
                int qty = (clickType == ClickType.QUICK_MOVE) ? 8 : 1;
                sellItemMatchingBuyingSlot(serverLevel, serverPlayer, slotId - GRID_SLOT_COUNT, qty);
            }
            return;
        }

        // Only clicks sell: Q, number keys and double-click keep their normal inventory meaning
        if (activeTab == TAB_MARKET && isTradeClick(clickType)
                && slotId >= TOTAL_MARKET_SLOTS && slotId < this.slots.size()) {
            if (player.level().isClientSide) {
                return;
            }
            if (player instanceof ServerPlayer serverPlayer && serverPlayer.level() instanceof ServerLevel serverLevel) {
                Slot clickedSlot = this.slots.get(slotId);
                if (clickedSlot != null && clickedSlot.hasItem()) {
                    ItemStack stackInSlot = clickedSlot.getItem();
                    if (!isPureEmeraldCurrency(stackInSlot.getItem())) {
                        int qty = (clickType == ClickType.QUICK_MOVE || dragType == 1)
                                ? Math.min(8, stackInSlot.getCount())
                                : 1;
                        sellPlayerItemToMarket(serverLevel, serverPlayer, clickedSlot, qty);
                        return;
                    }
                }
            }
        }

        super.clicked(slotId, dragType, clickType, player);
    }

    private static boolean isTradeClick(ClickType clickType) {
        return clickType == ClickType.PICKUP || clickType == ClickType.QUICK_MOVE;
    }

    private void buyFromSellingSlot(ServerLevel level, ServerPlayer player, int viewportSlot, int requestedQty) {
        if (!(level.getBlockEntity(this.marketPos) instanceof GeneralMarketBlockEntity marketBE)) {
            return;
        }
        VillageEconomy economy = marketBE.syncAndGetEconomy(level);
        if (economy == null) {
            this.statusMessage = "No linked village economy.";
            populateVillageGoods(level, null);
            broadcastChanges();
            syncToPlayer(player, null, null, this.statusMessage);
            return;
        }

        if (economy.areExportsBlocked()) {
            this.statusMessage = "Exports locked during " + economy.getMoodState().name() + ".";
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        ItemStack displayed = this.sellingContainer.getItem(viewportSlot);
        if (displayed.isEmpty()) {
            return;
        }

        ItemStack priced = displayed.copyWithCount(1); // the exact version shown, data included
        String itemName = priced.getHoverName().getString();
        int availableStock = economy.getStackCount(priced);
        if (availableStock <= 0) {
            this.statusMessage = "Out of stock: " + itemName;
            populateVillageGoods(level, economy);
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        long playerFragments = countPlayerEmeraldFragments(player);
        MarketCategory.BiomeMultipliers biome = BiomePriceManager.resolve(level.getBiome(marketPos));
        Map<VillagerProfession, Integer> census = VillageMarketUpdater.scanVillageCensus(level, marketPos);

        int maxAffordable = 0;
        long totalCost = 0L;
        while (maxAffordable < Math.min(Math.min(requestedQty, priced.getMaxStackSize()), availableStock)) {
            long next = MarketPricingEngine.calculateExportTotalFragments(economy, priced, maxAffordable + 1, biome, census);
            if (next > playerFragments) break;
            totalCost = next;
            maxAffordable++;
        }
        if (maxAffordable <= 0) {
            long unitPrice = MarketPricingEngine.calculateExportPriceFragments(economy, priced, biome, census);
            this.statusMessage = "Need " + formatFragments(unitPrice) + " to buy " + itemName + ".";
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        if (!spendPlayerEmeraldFragments(player, totalCost)) {
            this.statusMessage = "Could not collect enough emeralds.";
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        if (!economy.removeStack(priced, maxAffordable)) {
            givePlayerEmeraldFragments(player, totalCost);
            this.statusMessage = "Stock changed during trade.";
            populateVillageGoods(level, economy);
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        ItemStack boughtStack = priced.copyWithCount(maxAffordable);
        if (!player.getInventory().add(boughtStack)) {
            player.drop(boughtStack, false);
        }

        marketBE.setChanged();
        this.statusMessage = "Bought " + maxAffordable + "x " + itemName + " for " + formatFragments(totalCost) + ".";
        populateVillageGoods(level, economy);
        broadcastChanges();
        syncToPlayer(player, economy, level, this.statusMessage);
    }

    private void sellItemMatchingBuyingSlot(ServerLevel level, ServerPlayer player, int buyingViewportSlot, int requestedQty) {
        ItemStack displayed = this.buyingContainer.getItem(buyingViewportSlot);
        if (displayed.isEmpty()) {
            return;
        }
        Item targetItem = displayed.getItem();
        Inventory inv = player.getInventory();
        // Main slots only (armor and offhand have no menu slot), and never an enchanted or used item by accident
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack candidate = inv.getItem(i);
            if (!candidate.isEmpty() && candidate.is(targetItem) && ItemData.isPlain(candidate)) {
                int slotInMenu = TOTAL_MARKET_SLOTS + (i < 9 ? i + 27 : i - 9);
                sellPlayerItemToMarket(level, player, this.slots.get(slotInMenu), requestedQty);
                return;
            }
        }
        this.statusMessage = "No plain " + targetItem.getDescription().getString() + ". Click enchanted or used ones directly.";
        broadcastChanges();
        syncToPlayer(player, null, level, this.statusMessage);
    }

    private void sellPlayerItemToMarket(ServerLevel level, ServerPlayer player, Slot playerSlot, int requestedQty) {
        if (!(level.getBlockEntity(this.marketPos) instanceof GeneralMarketBlockEntity marketBE)) {
            return;
        }
        VillageEconomy economy = marketBE.syncAndGetEconomy(level);
        if (economy == null) {
            this.statusMessage = "No linked village economy.";
            broadcastChanges();
            syncToPlayer(player, null, null, this.statusMessage);
            return;
        }

        ItemStack stack = playerSlot.getItem();
        if (stack.isEmpty()) {
            return;
        }

        int sellQty = Math.min(requestedQty, stack.getCount());
        if (sellQty <= 0) {
            return;
        }
        if (!ItemData.canStore(stack, level.registryAccess())) {
            this.statusMessage = "The village can't take that. Empty it first.";
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        ItemStack sold = stack.copyWithCount(sellQty); // keeps enchantments, damage, names
        MarketCategory category = PriceCatalog.categoryOf(sold);
        if (economy.areExportsBlocked() && category != MarketCategory.FOOD) {
            this.statusMessage = "General sales locked during " + economy.getMoodState().name() + " (Food relief accepted).";
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        long payout = MarketPricingEngine.calculateInputTotalFragments(
                economy,
                sold,
                sellQty,
                BiomePriceManager.resolve(level.getBiome(marketPos)),
                VillageMarketUpdater.scanVillageCensus(level, marketPos)
        );

        stack.shrink(sellQty);
        if (stack.isEmpty()) {
            playerSlot.setByPlayer(ItemStack.EMPTY);
        } else {
            playerSlot.setChanged();
        }

        economy.addStack(sold, sellQty);
        givePlayerEmeraldFragments(player, payout);

        if (category == MarketCategory.FOOD) {
            VillageMarketUpdater.refreshComfortAndMood(level, economy);
        }

        marketBE.setChanged();
        this.statusMessage = "Sold " + sellQty + "x " + sold.getHoverName().getString() + " for +" + formatFragments(payout) + ".";
        populateVillageGoods(level, economy);
        broadcastChanges();
        syncToPlayer(player, economy, level, this.statusMessage);
    }

    public static long countPlayerEmeraldFragments(Player player) {
        return CurrencyMath.countInventoryFragments(player);
    }

    private static boolean spendPlayerEmeraldFragments(ServerPlayer player, long costFragments) {
        return CurrencyMath.payFromInventory(player, costFragments);
    }

    private static void givePlayerEmeraldFragments(ServerPlayer player, long fragments) {
        CurrencyMath.giveFragmentsToPlayer(player, fragments);
        player.getInventory().setChanged();
    }

    private static boolean isPureEmeraldCurrency(Item item) {
        return Denoms.contains(item);
    }

    public static String formatFragments(long fragments) {
        long emeralds = fragments / 9L;
        long rem = fragments % 9L;
        if (emeralds > 0L && rem > 0L) {
            return emeralds + "E " + rem + "f";
        } else if (emeralds > 0L) {
            return emeralds + (emeralds == 1L ? " Emerald" : " Emeralds");
        }
        return rem + "f";
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        this.sellingContainer.stopOpen(player);
        this.buyingContainer.stopOpen(player);
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(ContainerLevelAccess.create(player.level(), this.marketPos), player, ModBlocks.GENERAL_MARKET_BLOCK.get());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
    
    public void syncToPlayer(ServerPlayer player, @Nullable VillageEconomy economy,
	            @Nullable ServerLevel level, String status) {
    	this.statusMessage = status;
    	MarketCategory.BiomeMultipliers biomeMults = (level != null) ? BiomePriceManager.resolve(level.getBiome(this.marketPos)): null;
    	Map<VillagerProfession, Integer> census = (level != null && economy != null) ? VillageMarketUpdater.scanVillageCensus(level, this.marketPos): Map.of();
    	syncToPlayer(player, economy, census, biomeMults, status);
	}
	
	public void syncToPlayer(
			ServerPlayer player,
			@Nullable VillageEconomy economy,
			Map<VillagerProfession, Integer> census,
			@Nullable MarketCategory.BiomeMultipliers biomeMults,
			String status
	) {
		this.statusMessage = status;
		float foodDem = economy != null ? MarketPricingEngine.getDailyCategoryDemandMultiplier(economy, MarketCategory.FOOD, census, biomeMults) : 1.0f;
		float resDem = economy != null ? MarketPricingEngine.getDailyCategoryDemandMultiplier(economy, MarketCategory.RESOURCES, census, biomeMults) : 1.0f;
		float goodsDem = economy != null ? MarketPricingEngine.getDailyCategoryDemandMultiplier(economy, MarketCategory.GOODS, census, biomeMults) : 1.0f;
	
		long sellScrollState = GeneralMarketSyncPayload.packScroll(this.sellRowOffset, this.sellTotalRows);
		long buyScrollState = GeneralMarketSyncPayload.packScroll(this.buyRowOffset, this.buyTotalRows);
	
		PacketDistributor.sendToPlayer(player, GeneralMarketSyncPayload.create(
		marketPos, activeTab, villageName, economy, biomeMults,
		foodDem, resDem, goodsDem,
		sellScrollState, buyScrollState,
		collectSlotItems(),
		collectSlotPrices(),
		collectSellQuotes(player, economy, biomeMults, census),
		status));
	}
	
	private List<GeneralMarketSyncPayload.SlotPrice> collectSlotPrices() {
        List<GeneralMarketSyncPayload.SlotPrice> out = new ArrayList<>();
        for (int i = 0; i < GRID_SLOT_COUNT; i++) {
            long buyPrice = sellingContainer.getItem(i).isEmpty()
                    ? 0L
                    : sellingUnitPrices.getOrDefault(i, 0L);
            long sellPrice = buyingContainer.getItem(i).isEmpty()
                    ? 0L
                    : buyingUnitPrices.getOrDefault(i, 0L);

            if (buyPrice > 0L) {
                out.add(new GeneralMarketSyncPayload.SlotPrice(i, buyPrice, 0L));
            }
            if (sellPrice > 0L) {
                out.add(new GeneralMarketSyncPayload.SlotPrice(GRID_SLOT_COUNT + i, 0L, sellPrice));
            }
        }
        return out;
    }

	public void syncToPlayer(ServerPlayer player, @Nullable VillageEconomy economy, String statusMessage) {
		ServerLevel serverLevel = player.level() instanceof ServerLevel sl ? sl : null;
		syncToPlayer(player, economy, serverLevel, statusMessage);
	}
	
	private List<GeneralMarketSyncPayload.SlotItem> collectSlotItems() {
		List<GeneralMarketSyncPayload.SlotItem> out = new ArrayList<>();
		for (int i = 0; i < GRID_SLOT_COUNT; i++) {
			ItemStack sellStack = sellingContainer.getItem(i);
			if (!sellStack.isEmpty()) {
				out.add(new GeneralMarketSyncPayload.SlotItem(i, sellStack.copy(), sellingDbStocks.getOrDefault(i, 0)));
			}
			ItemStack buyStack = buyingContainer.getItem(i);
			if (!buyStack.isEmpty()) {
				out.add(new GeneralMarketSyncPayload.SlotItem(GRID_SLOT_COUNT + i, buyStack.copy(), buyingDbStocks.getOrDefault(i, 0)));
			}
		}
		return out;
	}
	
	public void applyClientSync(GeneralMarketSyncPayload p) {
		this.activeTab = Mth.clamp(p.activeTab(), TAB_MARKET, TAB_DENOM);
		this.marketSlotsActive = (this.activeTab == TAB_MARKET);
		
		this.villageName = p.villageName();
		this.villageFragments = p.emeraldFragments();
		this.comfortMultiplier = p.comfortMultiplier();
		this.moodName = p.moodName();
		this.exportsBlocked = p.exportsBlocked();
		this.villagerCount = p.villagerCount();
		this.bedCount = p.bedCount();
		this.foodDemandMult = p.foodDemandMult();
		this.resourceDemandMult = p.resourceDemandMult();
		this.goodsDemandMult = p.goodsDemandMult();
		this.biomeFoodMult = p.biomeFoodMult();
		this.biomeResourceMult = p.biomeResourceMult();
		this.biomeGoodsMult = p.biomeGoodsMult();
		this.statusMessage = p.statusMessage();
		
		this.sellRowOffset = GeneralMarketSyncPayload.unpackOffset(p.sellScrollState());
		this.sellTotalRows = GeneralMarketSyncPayload.unpackTotalRows(p.sellScrollState());
		this.buyRowOffset = GeneralMarketSyncPayload.unpackOffset(p.buyScrollState());
		this.buyTotalRows = GeneralMarketSyncPayload.unpackTotalRows(p.buyScrollState());
		
		this.sellingContainer.clearContent();
		this.buyingContainer.clearContent();
		this.sellingDbStocks.clear();
		this.buyingDbStocks.clear();
		for (GeneralMarketSyncPayload.SlotItem si : p.slotItems()) {
			ItemStack stack = si.stack().copy();
			if (stack.isEmpty()) continue;
			if (si.slot() >= 0 && si.slot() < GRID_SLOT_COUNT) {
				this.sellingContainer.setItem(si.slot(), stack);
				this.sellingDbStocks.put(si.slot(), si.stock());
			} else if (si.slot() >= GRID_SLOT_COUNT && si.slot() < TOTAL_MARKET_SLOTS) {
				this.buyingContainer.setItem(si.slot() - GRID_SLOT_COUNT, stack);
				this.buyingDbStocks.put(si.slot() - GRID_SLOT_COUNT, si.stock());
			}
		}
		this.sellingContainer.setChanged();
		this.buyingContainer.setChanged();
		
		this.sellingUnitPrices.clear();
		this.buyingUnitPrices.clear();
		for (GeneralMarketSyncPayload.SlotPrice s : p.slotPrices()) {
			if (s.slot() >= 0 && s.slot() < GRID_SLOT_COUNT) {
				this.sellingUnitPrices.put(s.slot(), s.buyPrice());
			} else if (s.slot() >= GRID_SLOT_COUNT && s.slot() < TOTAL_MARKET_SLOTS) {
				this.buyingUnitPrices.put(s.slot() - GRID_SLOT_COUNT, s.sellPrice());
			}
		}
	
		this.sellQuotes.clear();
		for (GeneralMarketSyncPayload.ItemQuote q : p.sellQuotes()) {
			this.sellQuotes.put(ItemKey.of(q.stack()), q.sellPrice());
		}
	}


    private List<GeneralMarketSyncPayload.ItemQuote> collectSellQuotes(
            ServerPlayer player,
            @Nullable VillageEconomy economy,
            @Nullable MarketCategory.BiomeMultipliers biomeMults,
            Map<VillagerProfession, Integer> census
    ) {
        if (economy == null || biomeMults == null) {
            return List.of();
        }
        Map<ItemKey, Long> quotes = new LinkedHashMap<>();
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize() && quotes.size() < MAX_QUOTES; i++) {
            ItemStack stack = inv.getItem(i);
            if (!ItemData.canStore(stack, player.registryAccess())) continue;
            ItemKey key = ItemKey.of(stack);
            if (quotes.containsKey(key)) continue;
            quotes.put(key, MarketPricingEngine.calculateInputPriceFragments(economy, stack, biomeMults, census));
        }
        List<GeneralMarketSyncPayload.ItemQuote> out = new ArrayList<>(quotes.size());
        quotes.forEach((key, price) -> out.add(new GeneralMarketSyncPayload.ItemQuote(key.toStack(1), price)));
        return out;
    }

    private static final class MarketDisplaySlot extends Slot {
        private final GeneralMarketMenu parentMenu;

        public MarketDisplaySlot(GeneralMarketMenu parentMenu, Container container, int slot, int x, int y) {
            super(container, slot, x, y);
            this.parentMenu = parentMenu;
        }

        @Override
        public boolean isActive() {
            return this.parentMenu.isMarketSlotsActive();
        }

        @Override
        public boolean mayPlace(ItemStack stack) {
            return false;
        }

        @Override
        public boolean mayPickup(Player player) {
            return false;
        }
    }
    
    public void populateForActiveTab(ServerLevel level, @Nullable VillageEconomy economy) {
        if (economy != null) {
            VillageNeeds.refreshIfStale(level, this.marketPos, economy);
        }
        if (this.activeTab == TAB_MARKET) {
            populateVillageGoods(level, economy);
        } else {
            sellingContainer.clearContent();
            buyingContainer.clearContent();
            sellingUnitPrices.clear();
            sellingDbStocks.clear();
            buyingUnitPrices.clear();
            buyingDbStocks.clear();
            sellingContainer.setChanged();
            buyingContainer.setChanged();
            refreshHeaderFromEconomy(economy);
        }
    }

    private void refreshHeaderFromEconomy(@Nullable VillageEconomy economy) {
        if (economy == null) {
            this.villageName = "Unlinked Market";
            this.moodName = "NORMAL";
            this.exportsBlocked = false;
            this.comfortMultiplier = 1.0f;
            this.villagerCount = 0;
            this.bedCount = 0;
            this.villageFragments = 0L;
            return;
        }
        this.villageName = "Village #" + economy.getVillageId().toString().substring(0, 8);
        this.moodName = economy.getMoodState().name();
        this.exportsBlocked = economy.areExportsBlocked();
        this.comfortMultiplier = economy.getComfortMultiplier();
        this.villagerCount = Math.max(1, economy.getVillagerCount());
        this.bedCount = economy.getBedCount();
        this.villageFragments = economy.getEmeraldFragments();
    }
    
    private static final class PlayerSlot extends Slot {
        private final GeneralMarketMenu parentMenu;

        public PlayerSlot(GeneralMarketMenu parentMenu, Container container, int slot, int x, int y) {
            super(container, slot, x, y);
            this.parentMenu = parentMenu;
        }

        @Override
        public boolean isActive() {
            return this.parentMenu.isPlayerSlotsActive();
        }
    }

    
    public void setPlayerSlotsActive(boolean active) {
        this.playerSlotsActive = active;
    }

    public boolean isPlayerSlotsActive() {
        return this.playerSlotsActive;
    }

    public void setActiveTab(int activeTab) {
        this.activeTab = Mth.clamp(activeTab, TAB_MARKET, TAB_DENOM);
        this.marketSlotsActive = (this.activeTab == TAB_MARKET);
    }

    public static long fallbackBasePrice(Item item) {
        return PriceCatalog.resolve(item).base();
    }
}