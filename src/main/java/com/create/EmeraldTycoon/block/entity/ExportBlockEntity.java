package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.block.ExportBlock;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.MarketPricingEngine;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import com.create.EmeraldTycoon.registry.ModBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.neoforged.neoforge.items.ItemStackHandler;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

public class ExportBlockEntity extends BlockEntity {
    public static final int FILTER_SLOTS = 9;
    public static final int MIN_EXPORT_AMOUNT = 1;
    public static final int MAX_EXPORT_AMOUNT = 64;
    private static final int PROCESS_INTERVAL_TICKS = 20;

    private final NonNullList<ItemStack> filterItems = NonNullList.withSize(FILTER_SLOTS, ItemStack.EMPTY);
    private final int[] filterAmounts = new int[FILTER_SLOTS];
    private final CoinInventory coins = new CoinInventory(this::setChanged);

    /**
     * Bought goods waiting for a funnel, chute or hopper, one slot per filter. Funnels only look at
     * slots that already hold something, so the purchase has to happen before they ask.
     */
    private final ItemStackHandler output = new ItemStackHandler(FILTER_SLOTS) {
        @Override
        protected void onContentsChanged(int slot) {
            setChanged();
        }
    };
    private final AutomationItemHandler automation = AutomationItemHandler.forExport(coins, output);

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
        if (blockEntity.localFallbackFragments > 0L && blockEntity.coins.add(blockEntity.localFallbackFragments)) {
            blockEntity.localFallbackFragments = 0L;
            blockEntity.setChanged();
        }
        blockEntity.coins.condense();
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
        // A mounted funnel (or hopper/chute below) wins over pushing into a touching inventory
        boolean pulled = hasAttachedExtractor(level);
        IItemHandler targetHandler = pulled ? null : MarketLinkHelper.findAttachedInventory(
                level, worldPosition, state.getValue(ExportBlock.FACING));
        if (!pulled && targetHandler == null) {
            return;
        }
        if (targetHandler != null) {
            emptyOutputInto(targetHandler);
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
        if (economy == null) {
            return; // paused until there's a village to buy from
        }
        if (economy.areExportsBlocked()) {
            // Protesting or violent riots halt all exports for the day
            return;
        }

        MarketCategory.BiomeMultipliers biomeMults = BiomePriceManager.resolve(level.getBiome(worldPosition));
        Map<VillagerProfession, Integer> census = VillageMarketUpdater.recentCensus(level, marketBE.getBlockPos(), economy);

        for (int slot = 0; slot < FILTER_SLOTS; slot++) {
            ItemStack filter = filterItems.get(slot);
            if (filter.isEmpty() || (pulled && !output.getStackInSlot(slot).isEmpty())) {
                continue;
            }

            for (ItemStack goods : economy.stockedStacks(filter.getItem())) {
                if (!ItemData.matchesFilter(goods, filter)) {
                    continue;
                }

                int requestedAmount = Mth.clamp(filterAmounts[slot], MIN_EXPORT_AMOUNT, Math.min(MAX_EXPORT_AMOUNT, goods.getMaxStackSize()));
                int candidateCount = Math.min(requestedAmount, economy.getStackCount(goods));
                while (candidateCount > 0 && MarketPricingEngine.calculateExportTotalFragments(
                        economy, goods, candidateCount, biomeMults, census) > coins.totalFragments()) {
                    candidateCount--;
                }
                if (candidateCount <= 0) {
                    continue;
                }

                int acceptedCount = pulled ? candidateCount : candidateCount - ItemHandlerHelper
                        .insertItemStacked(targetHandler, goods.copyWithCount(candidateCount), true).getCount();
                if (acceptedCount <= 0) {
                    continue;
                }

                long totalCost = MarketPricingEngine.calculateExportTotalFragments(economy, goods, acceptedCount, biomeMults, census);
                if (!coins.spend(totalCost)) {
                    continue;
                }
                if (!economy.removeStack(goods, acceptedCount)) {
                    coins.add(totalCost);
                    continue;
                }
                economy.addEmeraldFragments(totalCost);

                ItemStack bought = goods.copyWithCount(acceptedCount);
                if (pulled) {
                    output.setStackInSlot(slot, bought);
                } else {
                    ItemStack left = ItemHandlerHelper.insertItemStacked(targetHandler, bought, false);
                    if (!left.isEmpty()) { // the inventory changed under us; never delete paid goods
                        Containers.dropItemStack(level, worldPosition.getX(), worldPosition.getY() + 1, worldPosition.getZ(), left);
                    }
                }
                VillageEconomySaveData.get(level).markEconomyDirty();
                EconomyDatabaseManager.syncVillageToDatabase(economy);
                break; // one purchase per filter slot each cycle
            }
        }
    }

    /** Goods bought for a funnel that has since been removed move into the attached inventory. */
    private void emptyOutputInto(IItemHandler target) {
        for (int slot = 0; slot < output.getSlots(); slot++) {
            ItemStack waiting = output.getStackInSlot(slot);
            if (!waiting.isEmpty()) {
                output.setStackInSlot(slot, ItemHandlerHelper.insertItemStacked(target, waiting.copy(), false));
            }
        }
    }

    private boolean hasAttachedExtractor(ServerLevel level) {
        for (Direction dir : Direction.values()) {
            BlockPos neighbor = worldPosition.relative(dir);
            if (!level.isLoaded(neighbor)) continue;
            BlockState state = level.getBlockState(neighbor);
            if (dir == Direction.DOWN && state.is(ModBlockTags.EXPORT_PULLERS_BELOW) && isSwitchedOn(state)) {
                return true;
            }
            if (state.is(ModBlockTags.EXPORT_FUNNELS) && isSwitchedOn(state) && takesFrom(state, dir)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isSwitchedOn(BlockState state) {
        if (state.getBlock() instanceof HopperBlock) {
            return state.getValue(HopperBlock.ENABLED);
        }
        return !state.getOptionalValue(BlockStateProperties.POWERED).orElse(false);
    }

    /**
     * True when a funnel at {@code worldPosition.relative(dir)} is mounted on this block and set to
     * take items out. Reads Create's block state by property name, so Create isn't a dependency.
     */
    private static boolean takesFrom(BlockState funnel, Direction dir) {
        Optional<Direction> facing = funnel.getOptionalValue(BlockStateProperties.FACING)
                .or(() -> funnel.getOptionalValue(BlockStateProperties.HORIZONTAL_FACING));
        if (facing.isEmpty() || facing.get() != dir) {
            return false;
        }
        Property<?> extracting = funnel.getBlock().getStateDefinition().getProperty("extracting");
        if (extracting != null && !Boolean.TRUE.equals(funnel.getValue(extracting))) {
            return false;
        }
        // Belt funnels: "pulling" means it takes from the belt, into the block
        Property<?> shape = funnel.getBlock().getStateDefinition().getProperty("shape");
        return shape == null || !"pulling".equalsIgnoreCase(String.valueOf(funnel.getValue(shape)));
    }

    public CoinInventory getCoins() {
        return coins;
    }

    public ItemStackHandler getOutput() {
        return output;
    }

    public IItemHandler getAutomationHandler() {
        return automation;
    }

    public boolean isLinked(ServerLevel level) {
        return MarketLinkHelper.resolveLinkedEconomy(level,
                MarketLinkHelper.resolveMarket(level, linkedMarketPos, worldPosition)) != null;
    }

    public ItemStack getFilterItem(int slot) {
        if (slot < 0 || slot >= FILTER_SLOTS) return ItemStack.EMPTY;
        return filterItems.get(slot);
    }

    public void setFilterItem(int slot, ItemStack stack) {
        if (slot < 0 || slot >= FILTER_SLOTS) return;
        filterItems.set(slot, ItemData.filterGhost(stack));
        filterAmounts[slot] = MIN_EXPORT_AMOUNT; // a new filter starts at 1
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
        tag.put("Coins", coins.serializeNBT(registries));
        tag.put("Output", output.serializeNBT(registries));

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
        if (tag.contains("Coins")) {
            coins.deserializeNBT(registries, tag.getCompound("Coins"));
        }
        if (tag.contains("Output")) {
            output.deserializeNBT(registries, tag.getCompound("Output"));
        }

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