package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

import javax.annotation.Nullable;

public final class MarketLinkHelper {
    private MarketLinkHelper() {}

    @Nullable
    public static BlockPos findNearestMarketPos(ServerLevel level, BlockPos origin) {
        int linkRadius = EmeraldTycoonConfig.MARKET_LINK_RADIUS.get();
        double maxDistSq = (double) linkRadius * (double) linkRadius;

        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        BlockPos bestPos = null;
        double bestDistSq = Double.MAX_VALUE;

        for (BlockPos candidate : saveData.getMarketPositions()) {
            double distSq = candidate.distSqr(origin);
            if (distSq <= maxDistSq && distSq < bestDistSq) {
                if (!level.isLoaded(candidate) || level.getBlockEntity(candidate) instanceof GeneralMarketBlockEntity) {
                    bestDistSq = distSq;
                    bestPos = candidate.immutable();
                }
            }
        }
        return bestPos;
    }

    /** The closest loaded General Market whose census radius covers the villager, or null when they belong to none. */
    @Nullable
    public static BlockPos findMarketForVillager(ServerLevel level, BlockPos villagerPos) {
        double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
        double bestDistSq = radius * radius;
        BlockPos best = null;
        for (BlockPos candidate : VillageEconomySaveData.get(level).getMarketPositions()) {
            double distSq = candidate.distSqr(villagerPos);
            if (distSq <= bestDistSq && level.isLoaded(candidate)
                    && level.getBlockEntity(candidate) instanceof GeneralMarketBlockEntity) {
                bestDistSq = distSq;
                best = candidate.immutable();
            }
        }
        return best;
    }

    @Nullable
    public static GeneralMarketBlockEntity resolveMarket(ServerLevel level, @Nullable BlockPos cachedPos, BlockPos origin) {
        if (cachedPos != null && level.isLoaded(cachedPos)) {
            BlockEntity be = level.getBlockEntity(cachedPos);
            if (be instanceof GeneralMarketBlockEntity marketBE) {
                return marketBE;
            }
        }
        BlockPos found = findNearestMarketPos(level, origin);
        if (found != null && level.isLoaded(found) && level.getBlockEntity(found) instanceof GeneralMarketBlockEntity marketBE) {
            return marketBE;
        }
        return null;
    }

    @Nullable
    public static VillageEconomy resolveLinkedEconomy(ServerLevel level, @Nullable GeneralMarketBlockEntity marketBE) {
        if (marketBE == null) {
            return null;
        }
        return marketBE.syncAndGetEconomy(level);
    }

    /** Checks the preferred facing neighbor first, then falls back to any touching inventory block. */
    @Nullable
    public static IItemHandler findAttachedInventory(ServerLevel level, BlockPos origin, Direction preferredDir) {
        IItemHandler preferred = getValidInventoryAt(level, origin.relative(preferredDir), preferredDir.getOpposite());
        if (preferred != null) {
            return preferred;
        }
        for (Direction dir : Direction.values()) {
            if (dir == preferredDir) continue;
            IItemHandler handler = getValidInventoryAt(level, origin.relative(dir), dir.getOpposite());
            if (handler != null) {
                return handler;
            }
        }
        return null;
    }

    @Nullable
    private static IItemHandler getValidInventoryAt(ServerLevel level, BlockPos targetPos, Direction accessSide) {
        if (!level.isLoaded(targetPos)) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(targetPos);
        if (be instanceof ImportBlockEntity || be instanceof ExportBlockEntity) {
            return null;
        }
        return level.getCapability(Capabilities.ItemHandler.BLOCK, targetPos, accessSide);
    }
}