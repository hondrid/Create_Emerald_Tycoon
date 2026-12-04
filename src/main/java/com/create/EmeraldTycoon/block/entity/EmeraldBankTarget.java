package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.UUID;

import javax.annotation.Nullable;

public final class EmeraldBankTarget {
    private final ServerLevel level;
    private final BlockPos pos;
    @Nullable
    private final GeneralMarketBlockEntity marketBE;
    @Nullable
    private final VillageEconomy linkedEconomy;
    @Nullable
    private final ImportBlockEntity inputBE;
    @Nullable
    private final ExportBlockEntity exportBE;

    private EmeraldBankTarget(
            ServerLevel level,
            BlockPos pos,
            @Nullable GeneralMarketBlockEntity marketBE,
            @Nullable VillageEconomy linkedEconomy,
            @Nullable ImportBlockEntity inputBE,
            @Nullable ExportBlockEntity exportBE
    ) {
        this.level = level;
        this.pos = pos;
        this.marketBE = marketBE;
        this.linkedEconomy = linkedEconomy;
        this.inputBE = inputBE;
        this.exportBE = exportBE;
    }

    @Nullable
    public static EmeraldBankTarget resolve(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return null;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof GeneralMarketBlockEntity market) {
            VillageEconomy economy = market.syncAndGetEconomy(level);
            return new EmeraldBankTarget(level, pos, market, economy, null, null);
        }
        if (be instanceof ImportBlockEntity input) {
            GeneralMarketBlockEntity market = MarketLinkHelper.resolveMarket(level, input.getLinkedMarketPos(), pos);
            VillageEconomy economy = MarketLinkHelper.resolveLinkedEconomy(level, market);
            return new EmeraldBankTarget(level, pos, market, economy, input, null);
        }
        if (be instanceof ExportBlockEntity export) {
            GeneralMarketBlockEntity market = MarketLinkHelper.resolveMarket(level, export.getLinkedMarketPos(), pos);
            VillageEconomy economy = MarketLinkHelper.resolveLinkedEconomy(level, market);
            return new EmeraldBankTarget(level, pos, market, economy, null, export);
        }
        return null;
    }

    public boolean isLinkedToVillage() {
        return linkedEconomy != null;
    }

    public long getFragments() {
        if (linkedEconomy != null) {
            return linkedEconomy.getEmeraldFragments();
        }
        if (marketBE != null) {
            return marketBE.getLocalFallbackFragments();
        }
        if (inputBE != null) {
            return inputBE.getLocalFallbackFragments();
        }
        if (exportBE != null) {
            return exportBE.getLocalFallbackFragments();
        }
        return 0L;
    }

    public void addFragments(long amount) {
        if (amount <= 0L) return;
        if (linkedEconomy != null) {
            linkedEconomy.addEmeraldFragments(amount);
            VillageEconomySaveData.get(level).markEconomyDirty();
        } else if (marketBE != null) {
            marketBE.setLocalFallbackFragments(saturatingAdd(marketBE.getLocalFallbackFragments(), amount));
        } else if (inputBE != null) {
            inputBE.addLocalFallbackFragments(amount);
        } else if (exportBE != null) {
            exportBE.addLocalFallbackFragments(amount);
        }
    }

    public boolean tryRemoveFragments(long amount) {
        if (amount <= 0L) return true;
        if (linkedEconomy != null) {
            if (!linkedEconomy.removeEmeraldFragments(amount)) {
                return false;
            }
            VillageEconomySaveData.get(level).markEconomyDirty();
            return true;
        }
        if (marketBE != null) {
            long current = marketBE.getLocalFallbackFragments();
            if (current < amount) return false;
            marketBE.setLocalFallbackFragments(current - amount);
            return true;
        }
        if (inputBE != null) {
            return inputBE.removeLocalFallbackFragments(amount);
        }
        if (exportBE != null) {
            return exportBE.removeLocalFallbackFragments(amount);
        }
        return false;
    }

    private static long saturatingAdd(long a, long b) {
        long sum = a + b;
        return ((a ^ sum) & (b ^ sum)) < 0L ? Long.MAX_VALUE : sum;
    }

	public UUID getVillageId() 
	{
		return linkedEconomy.getVillageId();
	}
}