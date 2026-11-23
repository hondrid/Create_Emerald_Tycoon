package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.UUID;

public class GeneralMarketBlockEntity extends BlockEntity {
    @Nullable
    private UUID villageId;
    @Nullable
    private BlockPos linkedBellPos;
    private long localFallbackFragments = 0L;

    public GeneralMarketBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.GENERAL_MARKET.get(), pos, state);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (this.level instanceof ServerLevel serverLevel) {
            VillageEconomySaveData.get(serverLevel).registerMarketPos(this.worldPosition);
        }
    }

    @Override
    public void setRemoved() {
        if (this.level instanceof ServerLevel serverLevel && this.isRemoved()) {
            VillageEconomySaveData.get(serverLevel).unregisterMarketPos(this.worldPosition);
        }
        super.setRemoved();
    }

    public boolean bindNearestBell(ServerLevel level) {
        int searchRadius = EmeraldTycoonConfig.BELL_SEARCH_RADIUS.get();
        BlockPos nearestBell = findNearestBell(level, this.worldPosition, searchRadius);
        if (nearestBell == null) {
            this.linkedBellPos = null;
            this.villageId = null;
            setChanged();
            return false;
        }

        int currentDay = (int) (level.getDayTime() / 24000L);
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        saveData.registerMarketPos(this.worldPosition);
        VillageEconomy economy = saveData.getOrCreateForBell(nearestBell, currentDay);

        this.linkedBellPos = nearestBell.immutable();
        this.villageId = economy.getVillageId();

        VillageMarketUpdater.runLazyUpdateIfNeeded(level, this.worldPosition, economy);
        setChanged();
        return true;
    }

    @Nullable
    public VillageEconomy syncAndGetEconomy(ServerLevel level) {
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        saveData.registerMarketPos(this.worldPosition);

        if (linkedBellPos != null) {
            if (!level.isLoaded(linkedBellPos)) {
                return villageId != null ? saveData.getEconomy(villageId) : null;
            }
            if (!level.getBlockState(linkedBellPos).is(Blocks.BELL)) {
                int currentDay = (int) (level.getDayTime() / 24000L);
                saveData.recordBellBroken(linkedBellPos, currentDay);
                this.linkedBellPos = null;
                this.villageId = null;
                setChanged();
                return null;
            }
        }

        if (villageId == null) {
            return null;
        }

        int currentDay = (int) (level.getDayTime() / 24000L);
        VillageEconomy economy = saveData.getOrCreateEconomy(villageId, currentDay);
        VillageMarketUpdater.runLazyUpdateIfNeeded(level, this.worldPosition, economy);
        return economy;
    }

    @Nullable
    public static BlockPos findNearestBell(ServerLevel level, BlockPos origin, int radius) {
        BlockPos bestPos = null;
        double bestDistSq = Double.MAX_VALUE;
        int verticalRadius = Math.max(8, radius / 2);

        for (BlockPos candidate : BlockPos.betweenClosed(
                origin.offset(-radius, -verticalRadius, -radius),
                origin.offset(radius, verticalRadius, radius)
        )) {
            if (!level.isLoaded(candidate)) continue;
            if (level.getBlockState(candidate).is(Blocks.BELL)) {
                double distSq = candidate.distSqr(origin);
                if (distSq < bestDistSq) {
                    bestDistSq = distSq;
                    bestPos = candidate.immutable();
                }
            }
        }
        return bestPos;
    }

    public boolean isLinkedToVillage() {
        return villageId != null;
    }

    @Nullable
    public UUID getVillageId() {
        return villageId;
    }

    @Nullable
    public BlockPos getLinkedBellPos() {
        return linkedBellPos;
    }

    public long getLocalFallbackFragments() {
        return localFallbackFragments;
    }

    public void setLocalFallbackFragments(long fragments) {
        this.localFallbackFragments = Math.max(0L, fragments);
        setChanged();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (villageId != null) {
            tag.putUUID("VillageId", villageId);
        }
        if (linkedBellPos != null) {
            tag.put("LinkedBellPos", NbtUtils.writeBlockPos(linkedBellPos));
        }
        tag.putLong("LocalFallbackFragments", localFallbackFragments);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.villageId = tag.hasUUID("VillageId") ? tag.getUUID("VillageId") : null;
        this.linkedBellPos = NbtUtils.readBlockPos(tag, "LinkedBellPos").orElse(null);
        this.localFallbackFragments = tag.getLong("LocalFallbackFragments");
    }
}