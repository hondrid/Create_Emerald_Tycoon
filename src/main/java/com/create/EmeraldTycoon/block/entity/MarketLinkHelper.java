package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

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
}