package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.MarketPricingEngine;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.economy.db.EconomyDatabase;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.network.GeneralMarketSyncPayload;
import com.create.EmeraldTycoon.registry.ModBlocks;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class GeneralMarketMenu extends AbstractContainerMenu {

    public static final int TAB_GENERAL_TRADE = 0;
    public static final int TAB_VILLAGE_STATS = 1;
    public static final int TAB_PERSONAL_TRADE = 2;

    public static final int MARKET_COLS = 9;
    public static final int MARKET_ROWS = 2;
    public static final int MARKET_SLOT_COUNT = MARKET_COLS * MARKET_ROWS;

    // Layout coordinates shared with GeneralMarketScreen so slots and grid lines match 1:1
    public static final int MARKET_GRID_X = 12;
    public static final int MARKET_GRID_Y = 48;
    public static final int PLAYER_INV_X = 12;
    public static final int PLAYER_INV_Y = 106;
    public static final int PLAYER_HOTBAR_Y = 164;
    private static final int MAX_QUOTES = 48;

    private final BlockPos marketPos;
    private final Container marketInventory;
    private final Map<Integer, Long> slotBuyPrices = new LinkedHashMap<>();
    private final Map<Integer, Long> slotSellPrices = new LinkedHashMap<>();
    private boolean marketSlotsActive = true;

    // Cached client/server village stats for the Stats tab and UI
    private int activeTab = TAB_GENERAL_TRADE;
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
    private final Map<ResourceLocation, Long> sellQuotes = new HashMap<>();
    
    public GeneralMarketMenu(int containerId, Inventory playerInventory, BlockPos marketPos) {
        this(containerId, playerInventory, marketPos, new SimpleContainer(MARKET_SLOT_COUNT));
    }

    public GeneralMarketMenu(int containerId, Inventory playerInventory, FriendlyByteBuf extraData) {
        this(containerId, playerInventory, extraData.readBlockPos(), new SimpleContainer(MARKET_SLOT_COUNT));
    }

    private GeneralMarketMenu(int containerId, Inventory playerInventory, BlockPos marketPos, Container marketInventory) {
        super(ModMenuTypes.GENERAL_MARKET_MENU.get(), containerId);
        this.marketPos = marketPos;
        this.marketInventory = marketInventory;
        checkContainerSize(marketInventory, MARKET_SLOT_COUNT);
        marketInventory.startOpen(playerInventory.player);

        // 0 .. MARKET_SLOT_COUNT - 1 : Village Market Goods slots
        for (int row = 0; row < MARKET_ROWS; row++) {
            for (int col = 0; col < MARKET_COLS; col++) {
                int index = col + row * MARKET_COLS;
                int x = MARKET_GRID_X + col * 18;
                int y = MARKET_GRID_Y + row * 18;
                this.addSlot(new MarketDisplaySlot(this, marketInventory, index, x, y));
            }
        }

        // MARKET_SLOT_COUNT .. MARKET_SLOT_COUNT + 26 : Player main inventory (3x9)
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                int invIndex = col + row * 9 + 9;
                int x = PLAYER_INV_X + col * 18;
                int y = PLAYER_INV_Y + row * 18;
                this.addSlot(new Slot(playerInventory, invIndex, x, y));
            }
        }

        // MARKET_SLOT_COUNT + 27 .. MARKET_SLOT_COUNT + 35 : Player hotbar (1x9)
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

    public void setActiveTab(int activeTab) {
        this.activeTab = Math.max(TAB_GENERAL_TRADE, Math.min(TAB_PERSONAL_TRADE, activeTab));
    }

    public void setMarketSlotsActive(boolean active) {
        this.marketSlotsActive = active;
    }

    public boolean isMarketSlotsActive() {
        return this.marketSlotsActive;
    }

    public long getBuyPriceForSlot(int slotIndex) {
        return slotBuyPrices.getOrDefault(slotIndex, 0L);
    }

    public long getSellPriceForSlot(int slotIndex) {
        return slotSellPrices.getOrDefault(slotIndex, 0L);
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

    public void applySyncedState(
            String villageName,
            String moodName,
            int villagerCount,
            int bedCount,
            long villageFragments,
            String statusMessage,
            Map<Integer, Long> buyPrices,
            Map<Integer, Long> sellPrices
    ) {
        this.villageName = villageName;
        this.moodName = moodName;
        this.villagerCount = villagerCount;
        this.bedCount = bedCount;
        this.villageFragments = villageFragments;
        this.statusMessage = statusMessage;
        this.slotBuyPrices.clear();
        this.slotSellPrices.clear();
        this.slotBuyPrices.putAll(buyPrices);
        this.slotSellPrices.putAll(sellPrices);
    }

    public void populateVillageGoods(ServerLevel level, @Nullable VillageEconomy economy) {
        this.marketInventory.clearContent();
        this.slotBuyPrices.clear();
        this.slotSellPrices.clear();

        if (economy == null) {
            this.villageName = "Unlinked Market";
            this.moodName = "NORMAL";
            this.exportsBlocked = false;
            this.comfortMultiplier = 1.0f;
            this.villagerCount = 0;
            this.bedCount = 0;
            this.villageFragments = 0L;
            this.marketInventory.setChanged();
            return;
        }

        EconomyDatabaseManager.syncVillageToDatabase(economy);
        EconomyDatabase db = EconomyDatabaseManager.get();

        int slotIndex = 0;
        if (db != null) {
            try {
                for (EconomyDatabase.MarketItemRow row : db.getSellableStock(economy.getVillageId(), MARKET_SLOT_COUNT)) {
                    if (slotIndex >= MARKET_SLOT_COUNT) break;
                    ResourceLocation itemId = ResourceLocation.tryParse(row.itemId());
                    if (itemId == null) continue;
                    Item item = BuiltInRegistries.ITEM.get(itemId);
                    if (item == null || item == Items.AIR) continue;

                    int stackCount = Math.min(item.getDefaultMaxStackSize(), row.stock());
                    this.marketInventory.setItem(slotIndex, new ItemStack(item, stackCount));
                    this.slotBuyPrices.put(slotIndex, row.unitBuyFragments());
                    this.slotSellPrices.put(slotIndex, row.unitSellFragments());
                    slotIndex++;
                }
            } catch (SQLException ignored) {
                // Fall through to in-memory VillageEconomy stock if SQL query fails
            }
        }

        if (slotIndex == 0) {
            for (Map.Entry<ResourceLocation, Integer> entry : economy.getAllItemStock().entrySet()) {
                if (slotIndex >= MARKET_SLOT_COUNT) break;
                ResourceLocation itemId = entry.getKey();
                int stock = entry.getValue() != null ? entry.getValue() : 0;
                Item item = BuiltInRegistries.ITEM.get(itemId);
                if (item == null || item == Items.AIR || stock <= 0) continue;

                this.marketInventory.setItem(slotIndex, new ItemStack(item, Math.min(item.getDefaultMaxStackSize(), stock)));
                long buy = computeUnitBuyPrice(economy, item, itemId);
                this.slotBuyPrices.put(slotIndex, buy);
                this.slotSellPrices.put(slotIndex, computeUnitSellPrice(buy));
                slotIndex++;
            }
        }

        this.villageName = "Village #" + economy.getVillageId().toString().substring(0, 8);
        this.moodName = economy.getMoodState().name();
        this.exportsBlocked = economy.areExportsBlocked();
        this.comfortMultiplier = economy.getComfortMultiplier();
        this.villagerCount = economy.getVillagerCount();
        this.bedCount = economy.getBedCount();
        this.villageFragments = economy.getEmeraldFragments();
        this.marketInventory.setChanged();
    }

    @Override
    public void clicked(int slotId, int dragType, ClickType clickType, Player player) {
        if (slotId >= 0 && slotId < MARKET_SLOT_COUNT) {
            if (player.level().isClientSide) {
                return;
            }
            if (player instanceof ServerPlayer serverPlayer && serverPlayer.level() instanceof ServerLevel serverLevel) {
                int qty = (clickType == ClickType.QUICK_MOVE) ? 8 : 1;
                buyFromMarketSlot(serverLevel, serverPlayer, slotId, qty);
            }
            return;
        }

        if (slotId >= MARKET_SLOT_COUNT && slotId < this.slots.size()) {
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

    private void buyFromMarketSlot(ServerLevel level, ServerPlayer player, int slotId, int requestedQty) {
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

        ItemStack displayed = this.marketInventory.getItem(slotId);
        if (displayed.isEmpty()) {
            return;
        }

        Item item = displayed.getItem();
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        int availableStock = economy.getItemStock(itemId);
        if (availableStock <= 0) {
            this.statusMessage = "Out of stock: " + item.getDescription().getString();
            EconomyDatabaseManager.syncVillageToDatabase(economy);
            populateVillageGoods(level, economy);
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        long unitPrice = Math.max(1L, this.slotBuyPrices.getOrDefault(slotId, computeUnitBuyPrice(economy, item, itemId)));
        long playerFragments = countPlayerEmeraldFragments(player);

        int maxAffordable = (int) Math.min(requestedQty, Math.min(availableStock, playerFragments / unitPrice));
        if (maxAffordable <= 0) {
            this.statusMessage = "Need " + formatFragments(unitPrice) + " to buy " + item.getDescription().getString() + ".";
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        long totalCost = unitPrice * maxAffordable;
        if (!spendPlayerEmeraldFragments(player, totalCost)) {
            this.statusMessage = "Could not collect enough emeralds.";
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        if (!economy.removeItemStock(itemId, maxAffordable)) {
            givePlayerEmeraldFragments(player, totalCost);
            this.statusMessage = "Stock changed during trade.";
            EconomyDatabaseManager.syncVillageToDatabase(economy);
            populateVillageGoods(level, economy);
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }

        economy.addEmeraldFragments(totalCost);
        ItemStack boughtStack = new ItemStack(item, maxAffordable);
        if (!player.getInventory().add(boughtStack)) {
            player.drop(boughtStack, false);
        }

        marketBE.setChanged();
        EconomyDatabaseManager.syncVillageToDatabase(economy);
        this.statusMessage = "Bought " + maxAffordable + "x " + item.getDescription().getString() + " for " + formatFragments(totalCost) + ".";
        populateVillageGoods(level, economy);
        broadcastChanges();
        syncToPlayer(player, economy, level, this.statusMessage);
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

        Item item = stack.getItem();
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(item);
        int sellQty = Math.min(requestedQty, stack.getCount());
        if (sellQty <= 0) {
            return;
        }

        MarketCategory category = MarketCategory.classify(new ItemStack(item));
        if (economy.areExportsBlocked() && category != MarketCategory.FOOD) {
            this.statusMessage = "Exports/general sales locked during " + economy.getMoodState().name() + " (Food relief accepted).";
            broadcastChanges();
            syncToPlayer(player, economy, level, this.statusMessage);
            return;
        }
        
        long unitBuyPrice = computeUnitBuyPrice(economy, item, itemId);
        long unitSellPrice = computeUnitSellPrice(unitBuyPrice);
        long payout = unitSellPrice * sellQty;

        stack.shrink(sellQty);
        if (stack.isEmpty()) {
            playerSlot.setByPlayer(ItemStack.EMPTY);
        } else {
            playerSlot.setChanged();
        }

        economy.addItemStock(itemId, sellQty);
        economy.addEmeraldFragments(payout);
        givePlayerEmeraldFragments(player, payout);
        
        if (category == MarketCategory.FOOD) {
            int totalFood = VillageMarketUpdater.countStoredUnitsForCategory(economy, MarketCategory.FOOD);
            int totalStock = VillageMarketUpdater.countAllStoredUnits(economy);
            float updatedComfort = MarketPricingEngine.calculateComfortMultiplier(
                    totalFood, totalStock, economy.getVillagerCount(), economy.getBedCount()
            );
            economy.setComfortMultiplier(updatedComfort);

            long seed = economy.getVillageId().getMostSignificantBits() ^ level.getDayTime();
            VillageEconomy.MoodState nextMood = MarketPricingEngine.determineMoodState(
                    updatedComfort, economy.getVillagerCount(), economy.getBedCount(), seed
            );
            economy.setMoodState(nextMood);
        }
        
        marketBE.setChanged();
        EconomyDatabaseManager.syncVillageToDatabase(economy);

        this.statusMessage = "Sold " + sellQty + "x " + item.getDescription().getString() + " for +" + formatFragments(payout) + ".";
        populateVillageGoods(level, economy);
        broadcastChanges();
        syncToPlayer(player, economy, level, this.statusMessage);
    }

    public static long countPlayerEmeraldFragments(Player player) {
        long total = 0L;
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            if (stack.is(Items.EMERALD)) {
                total += stack.getCount() * 9L;
            } else if (stack.is(Items.EMERALD_BLOCK)) {
                total += stack.getCount() * 81L;
            }
        }
        return total;
    }

    private static boolean spendPlayerEmeraldFragments(ServerPlayer player, long costFragments) {
        long available = countPlayerEmeraldFragments(player);
        if (available < costFragments) {
            return false;
        }

        long remainingToSpend = costFragments;
        Inventory inv = player.getInventory();

        for (int i = 0; i < inv.getContainerSize() && remainingToSpend >= 9L; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.is(Items.EMERALD) && !stack.isEmpty()) {
                long canUse = Math.min(stack.getCount(), remainingToSpend / 9L);
                stack.shrink((int) canUse);
                remainingToSpend -= canUse * 9L;
            }
        }

        for (int i = 0; i < inv.getContainerSize() && remainingToSpend > 0L; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.is(Items.EMERALD_BLOCK) && !stack.isEmpty()) {
                stack.shrink(1);
                long change = 81L - remainingToSpend;
                remainingToSpend = 0L;
                if (change > 0L) {
                    givePlayerEmeraldFragments(player, change);
                }
            }
        }

        if (remainingToSpend > 0L) {
            for (int i = 0; i < inv.getContainerSize() && remainingToSpend > 0L; i++) {
                ItemStack stack = inv.getItem(i);
                if (stack.is(Items.EMERALD) && !stack.isEmpty()) {
                    stack.shrink(1);
                    long change = 9L - remainingToSpend;
                    remainingToSpend = 0L;
                    if (change > 0L) {
                        givePlayerEmeraldFragments(player, change);
                    }
                }
            }
        }

        inv.setChanged();
        return remainingToSpend == 0L;
    }

    private static void givePlayerEmeraldFragments(ServerPlayer player, long fragments) {
        if (fragments <= 0L) return;
        long emeralds = fragments / 9L;
        long rem = fragments % 9L;

        while (emeralds > 0L) {
            int give = (int) Math.min(emeralds, Items.EMERALD.getDefaultMaxStackSize());
            ItemStack emeraldStack = new ItemStack(Items.EMERALD, give);
            if (!player.getInventory().add(emeraldStack)) {
                player.drop(emeraldStack, false);
            }
            emeralds -= give;
        }

        if (rem > 0L) {
            ItemStack fallbackEmerald = new ItemStack(Items.EMERALD, 1);
            if (!player.getInventory().add(fallbackEmerald)) {
                player.drop(fallbackEmerald, false);
            }
        }
        player.getInventory().setChanged();
    }

    private static boolean isPureEmeraldCurrency(Item item) {
        return item == Items.EMERALD || item == Items.EMERALD_BLOCK;
    }

    public static long computeUnitBuyPrice(VillageEconomy economy, Item item, ResourceLocation itemId) {
        int stock = economy != null ? economy.getItemStock(itemId) : 8;
        float scarcity = stock <= 4 ? 1.35f : (stock >= 32 ? 0.80f : 1.0f);
        float base = lookupBaselineBuy(itemId, item);
        float moodMult = economy != null ? economy.getMoodState().priceMultiplier() : 1.0f;
        return Math.max(1L, Math.round(base * scarcity * moodMult));
    }

    public static long computeUnitSellPrice(long unitBuyPrice) {
        return Math.max(1L, (unitBuyPrice * 3L) / 4L);
    }

    public static long lookupBaselineBuy(ResourceLocation itemId, Item item) {
        EconomyDatabase db = EconomyDatabaseManager.get();
        if (db != null && itemId != null) {
            try {
                EconomyDatabase.BaselinePrice base = db.getBaselinePrice(itemId);
                if (base != null) {
                    return base.baseBuyFragments();
                }
            } catch (SQLException ignored) {
            }
        }
        int maxStack = item != null ? Math.max(1, item.getDefaultMaxStackSize()) : 64;
        if (maxStack == 1) return 45L;
        if (maxStack == 16) return 18L;
        return 6L;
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
        this.marketInventory.stopOpen(player);
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(ContainerLevelAccess.create(player.level(), this.marketPos), player, ModBlocks.GENERAL_MARKET_BLOCK.get());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
    
    public long getSellQuote(ResourceLocation itemId) {
        return sellQuotes.getOrDefault(itemId, 0L);
    }

    public void syncToPlayer(ServerPlayer player, @Nullable VillageEconomy economy, @Nullable ServerLevel level, String status) {
        MarketCategory.BiomeMultipliers biomeMults = (level != null)
                ? BiomePriceManager.resolve(level.getBiome(this.marketPos))
                : null;
        syncToPlayer(player, economy, Map.of(), biomeMults, status);
    }

    public void syncToPlayer(ServerPlayer player, @Nullable VillageEconomy economy,
            Map<VillagerProfession, Integer> census,
            @Nullable MarketCategory.BiomeMultipliers biomeMults, String status) {
        if (economy != null) {
            EconomyDatabaseManager.syncVillageToDatabase(economy);
        }
        float foodDem = economy != null ? MarketPricingEngine.getDailyCategoryDemandMultiplier(economy, MarketCategory.FOOD) : 1.0f;
        float resDem = economy != null ? MarketPricingEngine.getDailyCategoryDemandMultiplier(economy, MarketCategory.RESOURCES) : 1.0f;
        float goodsDem = economy != null ? MarketPricingEngine.getDailyCategoryDemandMultiplier(economy, MarketCategory.GOODS) : 1.0f;

        PacketDistributor.sendToPlayer(player, GeneralMarketSyncPayload.create(
                marketPos, activeTab, villageName, economy, biomeMults,
                foodDem, resDem, goodsDem,
                collectSlotPrices(), collectSellQuotes(player, economy), status));
    }

    private List<GeneralMarketSyncPayload.SlotPrice> collectSlotPrices() {
        List<GeneralMarketSyncPayload.SlotPrice> out = new ArrayList<>();
        for (int i = 0; i < MARKET_SLOT_COUNT; i++) {
            if (!marketInventory.getItem(i).isEmpty()) {
                out.add(new GeneralMarketSyncPayload.SlotPrice(i, getBuyPriceForSlot(i), getSellPriceForSlot(i)));
            }
        }
        return out;
    }

    private List<GeneralMarketSyncPayload.ItemQuote> collectSellQuotes(ServerPlayer player, @Nullable VillageEconomy economy) {
        if (economy == null) return List.of();
        Map<ResourceLocation, Long> quotes = new LinkedHashMap<>();
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize() && quotes.size() < MAX_QUOTES; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty() || isPureEmeraldCurrency(stack.getItem())) continue;
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (quotes.containsKey(id)) continue;
            // Same functions sellPlayerItemToMarket uses, so the tooltip matches the payout
            quotes.put(id, computeUnitSellPrice(computeUnitBuyPrice(economy, stack.getItem(), id)));
        }
        List<GeneralMarketSyncPayload.ItemQuote> out = new ArrayList<>(quotes.size());
        quotes.forEach((id, price) -> out.add(new GeneralMarketSyncPayload.ItemQuote(id, price)));
        return out;
    }

    public void syncToPlayer(ServerPlayer player, @Nullable VillageEconomy economy, String statusMessage) {
        ServerLevel serverLevel = player.level() instanceof ServerLevel sl ? sl : null;
        syncToPlayer(player, economy, serverLevel, statusMessage);
    }

    public void applyClientSync(GeneralMarketSyncPayload p) {
        this.activeTab = p.activeTab();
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

        this.slotBuyPrices.clear();
        this.slotSellPrices.clear();
        for (GeneralMarketSyncPayload.SlotPrice s : p.slotPrices()) {
            this.slotBuyPrices.put(s.slot(), s.buyPrice());
            this.slotSellPrices.put(s.slot(), s.sellPrice());
        }
        this.sellQuotes.clear();
        for (GeneralMarketSyncPayload.ItemQuote q : p.sellQuotes()) {
            this.sellQuotes.put(q.itemId(), q.sellPrice());
        }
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
}