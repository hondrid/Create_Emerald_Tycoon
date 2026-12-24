package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.block.ImportBlock;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.MarketPricingEngine;
import com.create.EmeraldTycoon.economy.PriceCatalog;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemStackHandler;

import javax.annotation.Nullable;
import java.util.Map;

public class ImportBlockEntity extends BlockEntity {
    private static final int PROCESS_INTERVAL_TICKS = 20;
    private static final int MAX_ITEMS_PER_CYCLE = 16;
    private static final int GOODS_SLOTS = 9;

    @Nullable
    private BlockPos linkedMarketPos;
    private long localFallbackFragments = 0L;
    private int tickCooldown = 0;
    private final CoinInventory coins = new CoinInventory(this::setChanged);

    /** Goods pushed in by funnels, chutes, hoppers or pipes, waiting to be sold. */
    private final ItemStackHandler goods = new ItemStackHandler(GOODS_SLOTS) {
        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return level != null && ItemData.canStore(stack, level.registryAccess());
        }

        @Override
        protected void onContentsChanged(int slot) {
            setChanged();
        }
    };
    private final AutomationItemHandler automation = AutomationItemHandler.forImport(coins, goods);

    public ImportBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.IMPORT_BLOCK.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, ImportBlockEntity blockEntity) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        if (++blockEntity.tickCooldown < PROCESS_INTERVAL_TICKS) {
            return;
        }
        blockEntity.tickCooldown = 0;
        // Value left in the old hidden buffer becomes real coins
        if (blockEntity.localFallbackFragments > 0L && blockEntity.coins.add(blockEntity.localFallbackFragments)) {
            blockEntity.localFallbackFragments = 0L;
            blockEntity.setChanged();
        }
        blockEntity.coins.condense();
        blockEntity.sellGoods(serverLevel, state);
    }

    public boolean refreshMarketLink(ServerLevel level) {
        GeneralMarketBlockEntity marketBE = MarketLinkHelper.resolveMarket(level, linkedMarketPos, worldPosition);
        BlockPos nextPos = marketBE != null ? marketBE.getBlockPos().immutable() : null;
        if ((linkedMarketPos == null && nextPos != null) || (linkedMarketPos != null && !linkedMarketPos.equals(nextPos))) {
            linkedMarketPos = nextPos;
            setChanged();
        }
        return marketBE != null;
    }

    /** Sells what automation pushed in first, then pulls from a touching inventory. */
    private void sellGoods(ServerLevel level, BlockState state) {
        Direction facing = state.getValue(ImportBlock.FACING);
        IItemHandler source = MarketLinkHelper.findAttachedInventory(level, worldPosition, facing);
        if ((source == null && !hasWaitingGoods()) || !refreshMarketLink(level)) {
            return;
        }
        GeneralMarketBlockEntity marketBE = MarketLinkHelper.resolveMarket(level, linkedMarketPos, worldPosition);
        VillageEconomy economy = MarketLinkHelper.resolveLinkedEconomy(level, marketBE);
        if (economy == null) {
            return; // paused: items stay where they are until there's a village to buy them
        }

        Sale sale = new Sale(level, economy,
                BiomePriceManager.resolve(level.getBiome(worldPosition)),
                VillageMarketUpdater.recentCensus(level, marketBE.getBlockPos(), economy));

        sale.sellFrom(goods);
        if (source != null) {
            sale.sellFrom(source);
        }
        if (sale.soldFood) {
            VillageMarketUpdater.refreshComfortAndMood(level, economy);
        }
    }

    private boolean hasWaitingGoods() {
        for (int slot = 0; slot < goods.getSlots(); slot++) {
            if (!goods.getStackInSlot(slot).isEmpty()) return true;
        }
        return false;
    }

    /** One cycle's worth of selling, shared between both sources. */
    private final class Sale {
        private final ServerLevel level;
        private final VillageEconomy economy;
        private final MarketCategory.BiomeMultipliers biomeMults;
        private final Map<VillagerProfession, Integer> census;
        private int remainingQuota = MAX_ITEMS_PER_CYCLE;
        private boolean soldFood = false;

        private Sale(ServerLevel level, VillageEconomy economy, MarketCategory.BiomeMultipliers biomeMults,
                     Map<VillagerProfession, Integer> census) {
            this.level = level;
            this.economy = economy;
            this.biomeMults = biomeMults;
            this.census = census;
        }

        private void sellFrom(IItemHandler handler) {
            for (int slot = 0; slot < handler.getSlots() && remainingQuota > 0; slot++) {
                ItemStack preview = handler.extractItem(slot, remainingQuota, true);
                if (!ItemData.canStore(preview, level.registryAccess())) {
                    continue;
                }
                // Don't take anything we couldn't pay for in full
                if (!coins.canAdd(MarketPricingEngine.calculateInputTotalFragments(
                        economy, preview, preview.getCount(), biomeMults, census))) {
                    continue; // a cheaper item in a later slot may still fit
                }

                ItemStack extracted = handler.extractItem(slot, preview.getCount(), false);
                if (extracted.isEmpty()) {
                    continue;
                }

                int count = extracted.getCount();
                remainingQuota -= count;
                long payout = MarketPricingEngine.calculateInputTotalFragments(economy, extracted, count, biomeMults, census);
                economy.addStack(extracted, count);
                coins.add(payout);
                soldFood |= PriceCatalog.categoryOf(extracted) == MarketCategory.FOOD;
                VillageEconomySaveData.get(level).markEconomyDirty();
                EconomyDatabaseManager.syncVillageToDatabase(economy);
            }
        }
    }

    public CoinInventory getCoins() {
        return coins;
    }

    public ItemStackHandler getGoods() {
        return goods;
    }

    public IItemHandler getAutomationHandler() {
        return automation;
    }

    public boolean isLinked(ServerLevel level) {
        return MarketLinkHelper.resolveLinkedEconomy(level,
                MarketLinkHelper.resolveMarket(level, linkedMarketPos, worldPosition)) != null;
    }

    public long getAvailableFragments(ServerLevel level) {
        GeneralMarketBlockEntity marketBE = MarketLinkHelper.resolveMarket(level, linkedMarketPos, worldPosition);
        VillageEconomy economy = MarketLinkHelper.resolveLinkedEconomy(level, marketBE);
        if (economy != null) {
            return economy.getEmeraldFragments();
        }
        return localFallbackFragments;
    }

    public long getLocalFallbackFragments() {
        return localFallbackFragments;
    }

    public void addLocalFallbackFragments(long amount) {
        if (amount > 0L) {
            long sum = this.localFallbackFragments + amount;
            this.localFallbackFragments = ((this.localFallbackFragments ^ sum) & (amount ^ sum)) < 0L ? Long.MAX_VALUE : sum;
            setChanged();
        }
    }

    public boolean removeLocalFallbackFragments(long amount) {
        if (amount <= 0L) return true;
        if (this.localFallbackFragments < amount) return false;
        this.localFallbackFragments -= amount;
        setChanged();
        return true;
    }

    @Nullable
    public BlockPos getLinkedMarketPos() {
        return linkedMarketPos;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (linkedMarketPos != null) {
            tag.put("LinkedMarketPos", NbtUtils.writeBlockPos(linkedMarketPos));
        }
        tag.putLong("LocalFallbackFragments", localFallbackFragments);
        tag.put("Coins", coins.serializeNBT(registries));
        tag.put("Goods", goods.serializeNBT(registries));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.linkedMarketPos = NbtUtils.readBlockPos(tag, "LinkedMarketPos").orElse(null);
        this.localFallbackFragments = Math.max(0L, tag.getLong("LocalFallbackFragments"));
        if (tag.contains("Coins")) {
            coins.deserializeNBT(registries, tag.getCompound("Coins"));
        }
        if (tag.contains("Goods")) {
            goods.deserializeNBT(registries, tag.getCompound("Goods"));
        }
    }
}