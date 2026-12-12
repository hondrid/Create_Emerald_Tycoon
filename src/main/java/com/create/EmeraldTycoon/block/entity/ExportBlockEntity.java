package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.block.ExportBlock;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.MarketPricingEngine;
import com.create.EmeraldTycoon.economy.PriceCatalog;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Map;

public class ExportBlockEntity extends BlockEntity {
    public static final int FILTER_SLOTS = 9;
    public static final int MIN_EXPORT_AMOUNT = 1;
    public static final int MAX_EXPORT_AMOUNT = 64;
    private static final int PROCESS_INTERVAL_TICKS = 20;

    private final NonNullList<ItemStack> filterItems = NonNullList.withSize(FILTER_SLOTS, ItemStack.EMPTY);
    private final int[] filterAmounts = new int[FILTER_SLOTS];

    @Nullable
    private BlockPos linkedMarketPos;
    private long localFallbackFragments = 0L;
    private int tickCooldown = 0;

    public ExportBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.EXPORT_BLOCK.get(), pos, state);
        Arrays.fill(this.filterAmounts, MIN_EXPORT_AMOUNT);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, ExportBlockEntity blockEntity) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        if (++blockEntity.tickCooldown < PROCESS_INTERVAL_TICKS) {
            return;
        }
        blockEntity.tickCooldown = 0;
        blockEntity.pushFilteredItemsToAttachedInventory(serverLevel, state);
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

    public boolean areExportsBlocked(ServerLevel level) {
        GeneralMarketBlockEntity marketBE = MarketLinkHelper.resolveMarket(level, linkedMarketPos, worldPosition);
        VillageEconomy economy = MarketLinkHelper.resolveLinkedEconomy(level, marketBE);
        return economy != null && economy.areExportsBlocked();
    }

    private void pushFilteredItemsToAttachedInventory(ServerLevel level, BlockState state) {
        Direction facing = state.getValue(ExportBlock.FACING);
        BlockPos attachedPos = worldPosition.relative(facing);
        if (!level.isLoaded(attachedPos)) {
            return;
        }

        IItemHandler targetHandler = level.getCapability(Capabilities.ItemHandler.BLOCK, attachedPos, facing.getOpposite());
        if (targetHandler == null) {
            return;
        }

        GeneralMarketBlockEntity marketBE = MarketLinkHelper.resolveMarket(level, linkedMarketPos, worldPosition);
        if (marketBE != null && !marketBE.getBlockPos().equals(linkedMarketPos)) {
            linkedMarketPos = marketBE.getBlockPos().immutable();
            setChanged();
        } else if (marketBE == null && linkedMarketPos != null) {
            linkedMarketPos = null;
            setChanged();
        }

        VillageEconomy economy = MarketLinkHelper.resolveLinkedEconomy(level, marketBE);
        if (economy != null && economy.areExportsBlocked()) {
            // Protesting or violent riots halt all exports for the day
            return;
        }

        MarketCategory.BiomeMultipliers biomeMults = BiomePriceManager.resolve(level.getBiome(worldPosition));
        Map<VillagerProfession, Integer> census = economy != null && marketBE != null
                ? VillageMarketUpdater.scanVillageCensus(level, marketBE.getBlockPos())
                : Map.of();

        for (int slot = 0; slot < FILTER_SLOTS; slot++) {
            ItemStack filter = filterItems.get(slot);
            if (filter.isEmpty()) {
                continue;
            }

            int requestedAmount = Mth.clamp(filterAmounts[slot], MIN_EXPORT_AMOUNT, Math.min(MAX_EXPORT_AMOUNT, filter.getMaxStackSize()));
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(filter.getItem());

            if (economy != null) {
                int availableStock = economy.getItemStock(itemId);
                if (availableStock <= 0) {
                    continue;
                }

                int candidateCount = Math.min(requestedAmount, availableStock);
                while (candidateCount > 0 && MarketPricingEngine.calculateExportTotalFragments(
                        economy, filter, candidateCount, biomeMults, census) > economy.getEmeraldFragments()) {
                    candidateCount--;
                }
                if (candidateCount <= 0) {
                    continue;
                }

                ItemStack toInsert = filter.copyWithCount(candidateCount);
                ItemStack remainder = ItemHandlerHelper.insertItemStacked(targetHandler, toInsert, true);
                int acceptedCount = candidateCount - remainder.getCount();
                if (acceptedCount <= 0) {
                    continue;
                }

                long totalCost = MarketPricingEngine.calculateExportTotalFragments(economy, filter, acceptedCount, biomeMults, census);
                if (economy.removeEmeraldFragments(totalCost) && economy.removeItemStock(itemId, acceptedCount)) {
                    ItemHandlerHelper.insertItemStacked(targetHandler, filter.copyWithCount(acceptedCount), false);
                    VillageEconomySaveData.get(level).markEconomyDirty();
                }
            } else {
                // Standalone fallback mode when out of range of a General Market
                MarketCategory category = MarketCategory.classify(filter);
                long unitCost = PriceCatalog.resolve(filter).base();
                long affordableCount = unitCost > 0L ? (localFallbackFragments / unitCost) : requestedAmount;
                int candidateCount = (int) Math.min(requestedAmount, affordableCount);
                if (candidateCount <= 0) {
                    continue;
                }

                ItemStack toInsert = filter.copyWithCount(candidateCount);
                ItemStack remainder = ItemHandlerHelper.insertItemStacked(targetHandler, toInsert, true);
                int acceptedCount = candidateCount - remainder.getCount();
                if (acceptedCount <= 0) {
                    continue;
                }

                long totalCost = unitCost * (long) acceptedCount;
                if (removeLocalFallbackFragments(totalCost)) {
                    ItemHandlerHelper.insertItemStacked(targetHandler, filter.copyWithCount(acceptedCount), false);
                }
            }
        }
    }

    public ItemStack getFilterItem(int slot) {
        if (slot < 0 || slot >= FILTER_SLOTS) return ItemStack.EMPTY;
        return filterItems.get(slot);
    }

    public void setFilterItem(int slot, ItemStack stack) {
        if (slot < 0 || slot >= FILTER_SLOTS) return;
        filterItems.set(slot, stack.isEmpty() ? ItemStack.EMPTY : new ItemStack(stack.getItem()));
        if (filterAmounts[slot] < MIN_EXPORT_AMOUNT) {
            filterAmounts[slot] = MIN_EXPORT_AMOUNT;
        }
        setChanged();
    }

    public int getFilterAmount(int slot) {
        if (slot < 0 || slot >= FILTER_SLOTS) return MIN_EXPORT_AMOUNT;
        return filterAmounts[slot];
    }

    public void setFilterAmount(int slot, int amount) {
        if (slot < 0 || slot >= FILTER_SLOTS) return;
        filterAmounts[slot] = Mth.clamp(amount, MIN_EXPORT_AMOUNT, MAX_EXPORT_AMOUNT);
        setChanged();
    }

    public void adjustFilterAmount(int slot, int delta) {
        if (slot < 0 || slot >= FILTER_SLOTS) return;
        setFilterAmount(slot, filterAmounts[slot] + delta);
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
        tag.putIntArray("FilterAmounts", filterAmounts);

        ListTag filterList = new ListTag();
        for (int i = 0; i < FILTER_SLOTS; i++) {
            ItemStack stack = filterItems.get(i);
            if (!stack.isEmpty()) {
                CompoundTag slotTag = new CompoundTag();
                slotTag.putInt("Slot", i);
                slotTag.put("Item", stack.save(registries));
                filterList.add(slotTag);
            }
        }
        tag.put("FilterItems", filterList);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.linkedMarketPos = NbtUtils.readBlockPos(tag, "LinkedMarketPos").orElse(null);
        this.localFallbackFragments = Math.max(0L, tag.getLong("LocalFallbackFragments"));

        Arrays.fill(this.filterAmounts, MIN_EXPORT_AMOUNT);
        int[] loadedAmounts = tag.getIntArray("FilterAmounts");
        for (int i = 0; i < Math.min(FILTER_SLOTS, loadedAmounts.length); i++) {
            this.filterAmounts[i] = Mth.clamp(loadedAmounts[i], MIN_EXPORT_AMOUNT, MAX_EXPORT_AMOUNT);
        }

        for (int i = 0; i < FILTER_SLOTS; i++) {
            filterItems.set(i, ItemStack.EMPTY);
        }
        ListTag filterList = tag.getList("FilterItems", Tag.TAG_COMPOUND);
        for (int i = 0; i < filterList.size(); i++) {
            CompoundTag slotTag = filterList.getCompound(i);
            int slot = slotTag.getInt("Slot");
            if (slot >= 0 && slot < FILTER_SLOTS && slotTag.contains("Item", Tag.TAG_COMPOUND)) {
                ItemStack parsed = ItemStack.parseOptional(registries, slotTag.getCompound("Item"));
                filterItems.set(slot, parsed.isEmpty() ? ItemStack.EMPTY : parsed.copyWithCount(1));
            }
        }
    }
}