package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.MarketPricingEngine;
import com.create.EmeraldTycoon.economy.VillageEconomy;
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

    private final BlockPos marketPos;
    private final Container marketInventory;
    private final Map<Integer, Long> slotBuyPrices = new LinkedHashMap<>();
    private final Map<Integer, Long> slotSellPrices = new LinkedHashMap<>();
    private boolean marketSlotsActive = true;

    // Cached client/server village stats for the Stats tab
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
    private List<GeneralMarketSyncPayload.StockEntry> stockEntries = List.of();
    private String statusMessage = "";
    private String villageName;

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
                this.addSlot(new MarketDisplaySlot(this,marketInventory, index, x, y));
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

    public int getVillagerCount() {
        return villagerCount;
    }

    public int getBedCount() {
        return bedCount;
    }

    public long getVillageFragments() {
        return villageFragments;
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
            this.marketInventory.setChanged();
            return;
        }

        int slotIndex = 0;
        for (Map.Entry<ResourceLocation, Integer> entry : economy.getAllItemStock().entrySet()) {
            if (slotIndex >= MARKET_SLOT_COUNT) {
                break;
            }
            ResourceLocation itemId = entry.getKey();
            int stock = entry.getValue() != null ? entry.getValue() : 0;
            if (itemId == null || stock <= 0) {
                continue;
            }

            Item item = BuiltInRegistries.ITEM.get(itemId);
            if (item == null || item == Items.AIR) {
                continue;
            }

            int stackCount = Math.min(item.getDefaultMaxStackSize(), stock);
            this.marketInventory.setItem(slotIndex, new ItemStack(item, stackCount));

            long unitBuy = computeUnitBuyPrice(economy, item, itemId);
            long unitSell = computeUnitSellPrice(unitBuy);
            this.slotBuyPrices.put(slotIndex, unitBuy);
            this.slotSellPrices.put(slotIndex, unitSell);
            slotIndex++;
        }

        this.villageName = "Village #" + economy.getVillageId().toString().substring(0, 8);
        this.moodName = economy.getMoodState().name();
        this.villagerCount = economy.getVillagerCount();
        this.bedCount = economy.getBedCount();
        this.villageFragments = economy.getEmeraldFragments();
        this.marketInventory.setChanged();
    }

    @Override
    public void clicked(int slotId, int dragType, ClickType clickType, Player player) {
        // 1) Clicking a Village Market slot -> Buy item using player's emeralds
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

        // 2) Clicking a Player Inventory slot -> Sell item to the village market
        if (slotId >= MARKET_SLOT_COUNT && slotId < this.slots.size()) {
            if (player.level().isClientSide) {
                return;
            }
            if (player instanceof ServerPlayer serverPlayer && serverPlayer.level() instanceof ServerLevel serverLevel) {
                Slot clickedSlot = this.slots.get(slotId);
                if (clickedSlot != null && clickedSlot.hasItem()) {
                    ItemStack stackInSlot = clickedSlot.getItem();
                    // Only sell non-emerald trade items on click (right-click or shift-click sells batch)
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
            broadcastChanges();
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
            populateVillageGoods(level, economy);
            broadcastChanges();
            return;
        }

        long unitPrice = Math.max(1L, this.slotBuyPrices.getOrDefault(slotId, computeUnitBuyPrice(economy, item, itemId)));
        long playerFragments = countPlayerEmeraldFragments(player);

        int maxAffordable = (int) Math.min(requestedQty, Math.min(availableStock, playerFragments / unitPrice));
        if (maxAffordable <= 0) {
            this.statusMessage = "Need " + formatFragments(unitPrice) + " to buy " + item.getDescription().getString() + ".";
            broadcastChanges();
            return;
        }

        long totalCost = unitPrice * maxAffordable;
        if (!spendPlayerEmeraldFragments(player, totalCost)) {
            this.statusMessage = "Could not collect enough emeralds.";
            broadcastChanges();
            return;
        }

        if (!economy.removeItemStock(itemId, maxAffordable)) {
            givePlayerEmeraldFragments(player, totalCost);
            this.statusMessage = "Stock changed during trade.";
            populateVillageGoods(level, economy);
            broadcastChanges();
            return;
        }

        economy.addEmeraldFragments(totalCost);
        ItemStack boughtStack = new ItemStack(item, maxAffordable);
        if (!player.getInventory().add(boughtStack)) {
            player.drop(boughtStack, false);
        }

        marketBE.setChanged();
        this.statusMessage = "Bought " + maxAffordable + "x " + item.getDescription().getString() + " for " + formatFragments(totalCost) + ".";
        populateVillageGoods(level, economy);
        broadcastChanges();
    }

    private void sellPlayerItemToMarket(ServerLevel level, ServerPlayer player, Slot playerSlot, int requestedQty) {
        if (!(level.getBlockEntity(this.marketPos) instanceof GeneralMarketBlockEntity marketBE)) {
            return;
        }
        VillageEconomy economy = marketBE.syncAndGetEconomy(level);
        if (economy == null) {
            this.statusMessage = "No linked village economy.";
            broadcastChanges();
            return;
        }
        if (economy.areExportsBlocked()) {
            this.statusMessage = "Market trades blocked during " + economy.getMoodState().name() + ".";
            broadcastChanges();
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
        marketBE.setChanged();

        this.statusMessage = "Sold " + sellQty + "x " + item.getDescription().getString() + " for +" + formatFragments(payout) + ".";
        populateVillageGoods(level, economy);
        broadcastChanges();
    }

    // --- Emerald currency helpers (1 Emerald = 9 fragments, 1 Emerald Block = 81 fragments) ---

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

        // Spend emeralds first (9 fragments each)
        for (int i = 0; i < inv.getContainerSize() && remainingToSpend >= 9L; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.is(Items.EMERALD) && !stack.isEmpty()) {
                long canUse = Math.min(stack.getCount(), remainingToSpend / 9L);
                stack.shrink((int) canUse);
                remainingToSpend -= canUse * 9L;
            }
        }

        // Break an emerald block (81 fragments) if still short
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

        // If a single emerald (9 fragments) was over-spent on a smaller fragment price, return change in emeralds if >= 9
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

        // If remainder fragments exist, convert to whole emeralds if you have a fragment item or round cleanly
        if (rem > 0L) {
            // If you register a custom emerald_fragment item, give `rem` of that item here.
            // Without a custom fragment item, give 1 emerald so players aren't shorted on small payouts.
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
        float base = Math.max(2.0f, (100f / item.getDefaultMaxStackSize()) * 3.0f);
        float moodMult = economy != null ? economy.getMoodState().priceMultiplier() : 1.0f;
        return Math.max(1L, Math.round(base * scarcity * moodMult));
    }

    public static long computeUnitSellPrice(long unitBuyPrice) {
        return Math.max(1L, (unitBuyPrice * 3L) / 4L);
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
        // Handled explicitly via clicked() for buy/sell interactions
        return ItemStack.EMPTY;
    }
    
    public void syncToPlayer(
            ServerPlayer player,
            @Nullable VillageEconomy economy,
            Map<VillagerProfession, Integer> census,
            @Nullable MarketCategory.BiomeMultipliers biomeMults,
            String status
    ) {
        float foodDem = economy != null ? MarketPricingEngine.getDailyCategoryDemandMultiplier(economy, MarketCategory.FOOD) : 1.0f;
        float resDem = economy != null ? MarketPricingEngine.getDailyCategoryDemandMultiplier(economy, MarketCategory.RESOURCES) : 1.0f;
        float goodsDem = economy != null ? MarketPricingEngine.getDailyCategoryDemandMultiplier(economy, MarketCategory.GOODS) : 1.0f;

        GeneralMarketSyncPayload payload = GeneralMarketSyncPayload.fromEconomy(
                marketPos, activeTab, economy, biomeMults, foodDem, resDem, goodsDem, status
        );
        applyClientSync(payload);
        PacketDistributor.sendToPlayer(player, payload);
    }
    
    public void applyClientSync(GeneralMarketSyncPayload payload) {
        this.activeTab = payload.activeTab();
        this.villageFragments = payload.emeraldFragments();
        this.comfortMultiplier = payload.comfortMultiplier();
        this.moodName = payload.moodName();
        this.exportsBlocked = payload.exportsBlocked();
        this.villagerCount = payload.villagerCount();
        this.bedCount = payload.bedCount();
        this.foodDemandMult = payload.foodDemandMult();
        this.resourceDemandMult = payload.resourceDemandMult();
        this.goodsDemandMult = payload.goodsDemandMult();
        this.biomeFoodMult = payload.biomeFoodMult();
        this.biomeResourceMult = payload.biomeResourceMult();
        this.biomeGoodsMult = payload.biomeGoodsMult();
        this.stockEntries = payload.stockEntries();
        this.statusMessage = payload.statusMessage();
    }

    public void setActiveTab(int activeTab) {
        this.activeTab = Math.max(0, Math.min(2, activeTab));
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
    
    public void setMarketSlotsActive(boolean active) {
        this.marketSlotsActive = active;
    }

    public boolean isMarketSlotsActive() {
        return this.marketSlotsActive;
    }
}