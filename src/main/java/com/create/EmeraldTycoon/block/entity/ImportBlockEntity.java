package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.block.ImportBlock;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.MarketPricingEngine;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.economy.VillageNeeds;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

import javax.annotation.Nullable;
import java.util.Map;

public class ImportBlockEntity extends BlockEntity {
    private static final int PROCESS_INTERVAL_TICKS = 20;
    private static final int MAX_ITEMS_PER_CYCLE = 16;

    @Nullable
    private BlockPos linkedMarketPos;
    private long localFallbackFragments = 0L;
    private int tickCooldown = 0;
    private final CoinInventory coins = new CoinInventory(this::setChanged);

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
        blockEntity.pullAndSellFromAttachedInventory(serverLevel, state);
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

    private void pullAndSellFromAttachedInventory(ServerLevel level, BlockState state) {
        Direction facing = state.getValue(ImportBlock.FACING);
        BlockPos attachedPos = worldPosition.relative(facing);
        // Another Input block's inventory holds payouts, never goods
        if (!level.isLoaded(attachedPos) || level.getBlockEntity(attachedPos) instanceof ImportBlockEntity) {
            return;
        }

        IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, attachedPos, facing.getOpposite());
        if (handler == null || !refreshMarketLink(level)) {
            return;
        }
        GeneralMarketBlockEntity marketBE = MarketLinkHelper.resolveMarket(level, linkedMarketPos, worldPosition);
        VillageEconomy economy = MarketLinkHelper.resolveLinkedEconomy(level, marketBE);
        if (economy == null) {
            return; // paused: items stay where they are until there's a village to buy them
        }

        MarketCategory.BiomeMultipliers biomeMults = BiomePriceManager.resolve(level.getBiome(worldPosition));
        Map<VillagerProfession, Integer> census = VillageMarketUpdater.scanVillageCensus(level, marketBE.getBlockPos());

        int remainingQuota = MAX_ITEMS_PER_CYCLE;
        boolean soldFood = false;
        for (int slot = 0; slot < handler.getSlots() && remainingQuota > 0; slot++) {
            ItemStack preview = handler.extractItem(slot, remainingQuota, true);
            if (!isSellable(preview)) {
                continue;
            }
            // Don't take anything we couldn't pay for in full
            if (!coins.canAdd(MarketPricingEngine.calculateInputTotalFragments(
                    economy, preview, preview.getCount(), biomeMults, census))) {
                break;
            }

            ItemStack extracted = handler.extractItem(slot, preview.getCount(), false);
            if (extracted.isEmpty()) {
                continue;
            }

            int count = extracted.getCount();
            remainingQuota -= count;
            long payout = MarketPricingEngine.calculateInputTotalFragments(economy, extracted, count, biomeMults, census);
            economy.addItemStock(BuiltInRegistries.ITEM.getKey(extracted.getItem()), count);
            coins.add(payout);
            soldFood |= MarketCategory.classify(extracted) == MarketCategory.FOOD;
            com.create.EmeraldTycoon.economy.VillageEconomySaveData.get(level).markEconomyDirty();
        }
        if (soldFood) {
            VillageMarketUpdater.refreshComfortAndMood(level, economy);
        }
    }

    /** Never sells currency, or containers whose contents would be destroyed. */
    private static boolean isSellable(ItemStack stack) {
        return !stack.isEmpty()
                && !VillageNeeds.isCurrency(stack)
                && !stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyItems().iterator().hasNext()
                && stack.getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY).isEmpty();
    }

    public CoinInventory getCoins() {
        return coins;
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
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.linkedMarketPos = NbtUtils.readBlockPos(tag, "LinkedMarketPos").orElse(null);
        this.localFallbackFragments = Math.max(0L, tag.getLong("LocalFallbackFragments"));
        if (tag.contains("Coins")) {
            coins.deserializeNBT(registries, tag.getCompound("Coins"));
        }
    }
}