package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.economy.VillagerCare;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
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
    private static final int HOUSEKEEPING_INTERVAL_TICKS = 100; // Every 5 seconds

    @Nullable
    private UUID villageId;
    @Nullable
    private BlockPos linkedBellPos;
    private long localFallbackFragments = 0L;
    private int tickCooldown = 0;
 // Add these fields to GeneralMarketBlockEntity:
    public int time;
    public float flip;
    public float oFlip;
    public float flipT;
    public float flipA;
    public float open;
    public float oOpen;
    public float rot;
    public float oRot;
    public float tRot;
    private static final net.minecraft.util.RandomSource BOOK_RANDOM = net.minecraft.util.RandomSource.create();

    public GeneralMarketBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.GENERAL_MARKET_BLOCK.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, GeneralMarketBlockEntity blockEntity) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        if (++blockEntity.tickCooldown < HOUSEKEEPING_INTERVAL_TICKS) {
            return;
        }
        blockEntity.tickCooldown = 0;

        // Newcomers (grown up, cured, moved in or loaded late) get their names here
        VillagerRoster.nearby(serverLevel, pos).forEach(VillagerRoster::ensureNamed);

        VillageEconomySaveData saveData = VillageEconomySaveData.get(serverLevel);
        saveData.registerMarketPos(pos);
        if (blockEntity.villageId != null && serverLevel.dimension() == Level.OVERWORLD) {
            saveData.recordMarketVillage(pos, blockEntity.villageId);
        }

        if (blockEntity.villageId != null) {
            VillageEconomy economy = saveData.getEconomy(blockEntity.villageId);
            if (economy != null) {
                VillagerCare.litter(serverLevel, pos, economy, HOUSEKEEPING_INTERVAL_TICKS);
            }
        }
    }

    @Nullable
    public VillageEconomy syncAndGetEconomy(ServerLevel level) {
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);

        // 1. Validate existing bell link or search for a nearby bell
        if (linkedBellPos != null && level.isLoaded(linkedBellPos)) {
            if (!isBellBlock(level, linkedBellPos)) {
                linkedBellPos = null;
                setChanged();
            }
        }

        if (linkedBellPos == null) {
            BlockPos foundBell = findNearestBell(level, worldPosition);
            if (foundBell != null) {
                linkedBellPos = foundBell.immutable();
                int currentDay = (int) (level.getDayTime() / 24000L);
                setChanged();
                VillageEconomy bound = saveData.getOrCreateForBell(linkedBellPos, currentDay);
                if (bound == null) {
                    return null; // unreadable: keep the link and try again later
                }
                this.villageId = bound.getVillageId();
            }
        } else {
            int currentDay = (int) (level.getDayTime() / 24000L);
            VillageEconomy bound = saveData.getOrCreateForBell(linkedBellPos, currentDay);
            if (bound == null) {
                return null;
            }
            if (this.villageId == null || !this.villageId.equals(bound.getVillageId())) {
                this.villageId = bound.getVillageId();
                setChanged();
            }
        }

        if (this.villageId == null) {
            return null;
        }

        VillageEconomy economy = saveData.getEconomy(this.villageId);
        if (economy == null) {
            if (saveData.isUnreadable(this.villageId)) {
                return null; // a failed read is no reason to unlink
            }
            this.villageId = null;
            this.linkedBellPos = null;
            setChanged();
            return null;
        }

        if (!VillageMarketUpdater.runLazyUpdateIfNeeded(level, this.worldPosition, economy)) {
            this.villageId = null;
            this.linkedBellPos = null;
            setChanged();
            return null;
        }

        EconomyDatabaseManager.syncVillageToDatabase(economy);
        return economy;
    }

    @Nullable
    public BlockPos findNearestBell(ServerLevel level, BlockPos center) {
        int radius = EmeraldTycoonConfig.MARKET_LINK_RADIUS.get();
        int verticalRadius = Math.min(24, Math.max(8, radius / 2));
        BlockPos closest = null;
        double closestDistSq = Double.MAX_VALUE;

        for (BlockPos candidate : BlockPos.betweenClosed(
                center.offset(-radius, -verticalRadius, -radius),
                center.offset(radius, verticalRadius, radius)
        )) {
            if (!level.isLoaded(candidate)) continue;
            if (isBellBlock(level, candidate)) {
                double distSq = candidate.distSqr(center);
                if (distSq < closestDistSq) {
                    closestDistSq = distSq;
                    closest = candidate.immutable();
                }
            }
        }
        return closest;
    }

    private static boolean isBellBlock(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).is(Blocks.BELL);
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
        this.localFallbackFragments = Math.max(0L, tag.getLong("LocalFallbackFragments"));
    }

    @Nullable
    public BlockPos linkNearestBell(ServerLevel level) {
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        saveData.registerMarketPos(this.worldPosition);

        BlockPos foundBell = findNearestBell(level, this.worldPosition);
        if (foundBell == null) {
            this.linkedBellPos = null;
            this.villageId = null;
            setChanged();
            return null;
        }

        BlockPos immutableBell = foundBell.immutable();
        int currentDay = (int) (level.getDayTime() / 24000L);
        VillageEconomy economy = saveData.getOrCreateForBell(immutableBell, currentDay);

        this.linkedBellPos = immutableBell;
        this.villageId = economy != null ? economy.getVillageId() : null;
        EconomyDatabaseManager.syncVillageToDatabase(economy);
        setChanged();
        return immutableBell;
    }
    
    public static void bookAnimationTick(net.minecraft.world.level.Level level,
            net.minecraft.core.BlockPos pos,
            net.minecraft.world.level.block.state.BlockState state,
            GeneralMarketBlockEntity be) 
    {
		be.oOpen = be.open;
		be.oRot = be.rot;
		net.minecraft.world.entity.player.Player nearestPlayer =
		level.getNearestPlayer((double) pos.getX() + 0.5D, (double) pos.getY() + 0.5D, (double) pos.getZ() + 0.5D, 3.0D, false);
		
		if (nearestPlayer != null) 
		{
			double dx = nearestPlayer.getX() - ((double) pos.getX() + 0.5D);
			double dz = nearestPlayer.getZ() - ((double) pos.getZ() + 0.5D);
			be.tRot = (float) net.minecraft.util.Mth.atan2(dz, dx);
			be.open += 0.1F;
			if (be.open < 0.5F || BOOK_RANDOM.nextInt(40) == 0) 
			{
				float prevFlipT = be.flipT;
				do 
				{
					be.flipT += (float) (BOOK_RANDOM.nextInt(4) - BOOK_RANDOM.nextInt(4));
				} while (prevFlipT == be.flipT);
			}
		} else {
			be.tRot += 0.02F;
			be.open -= 0.1F;
		}
		
		while (be.rot >= (float) Math.PI) be.rot -= ((float) Math.PI * 2F);
		while (be.rot < -(float) Math.PI) be.rot += ((float) Math.PI * 2F);
		while (be.tRot >= (float) Math.PI) be.tRot -= ((float) Math.PI * 2F);
		while (be.tRot < -(float) Math.PI) be.tRot += ((float) Math.PI * 2F);
		
		float deltaRot = be.tRot - be.rot;
		while (deltaRot >= (float) Math.PI) deltaRot -= ((float) Math.PI * 2F);
		while (deltaRot < -(float) Math.PI) deltaRot += ((float) Math.PI * 2F);
		
		be.rot += deltaRot * 0.4F;
		be.open = net.minecraft.util.Mth.clamp(be.open, 0.0F, 1.0F);
		++be.time;
		be.oFlip = be.flip;
		float flipDelta = (be.flipT - be.flip) * 0.4F;
		flipDelta = net.minecraft.util.Mth.clamp(flipDelta, -0.2F, 0.2F);
		be.flipA += (flipDelta - be.flipA) * 0.9F;
		be.flip += be.flipA;
	}
}