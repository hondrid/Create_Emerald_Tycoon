package com.create.EmeraldTycoon.diplomacy;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;

/** What travellers do at an inn: potter about by day, and take any free bed at night. */
final class InnRest {
    /** Beds this far from the marker count as part of the inn. */
    private static final int BED_RADIUS = 12;
    private static final int STROLL_RADIUS = 5;
    private static final int STROLL_INTERVAL = 200;
    private static final int BED_SEARCH_INTERVAL = 100;
    /** If the bed still hasn't been reached after this long, the villager is put in it. */
    private static final int BED_PATIENCE = 600;

    private InnRest() {}

    static void rest(ServerLevel level, Trip trip, Trip.Member member, Villager villager, BlockPos inn, int tick) {
        long time = Math.floorMod(level.getDayTime(), 24000L);
        boolean night = time >= 12000L && time < 23500L;

        // Get up before the chunk stops ticking, or the bed would stay marked as occupied
        if (villager.isSleeping() && (!night || !level.isPositionEntityTicking(villager.blockPosition()))) {
            villager.stopSleeping();
        }
        if (villager.isSleeping()) {
            villager.setNoAi(true);
            return;
        }
        if (villager.isNoAi()) villager.setNoAi(false);

        if (night && goToBed(level, trip, member, villager, inn, tick)) return;

        int index = trip.members.indexOf(member);
        if (member.stroll == null || (tick + index * 37) % STROLL_INTERVAL == 0) {
            member.stroll = strollSpot(level, villager, inn);
        }
        walkTo(villager, member.stroll, 0.4F);
    }

    private static boolean goToBed(ServerLevel level, Trip trip, Trip.Member member, Villager villager,
                                   BlockPos inn, int tick) {
        if (member.bed != null && !isFreeBed(level, member.bed)) {
            member.bed = null;
        }
        if (member.bed == null) {
            int index = trip.members.indexOf(member);
            if ((tick + index * 7) % BED_SEARCH_INTERVAL != 0) return false;
            member.bed = findBed(level, trip, member, inn);
            member.bedTicks = 0;
            if (member.bed == null) return false;
        }
        if (member.bed.distSqr(villager.blockPosition()) <= 4.0 || ++member.bedTicks > BED_PATIENCE) {
            villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            villager.getNavigation().stop();
            villager.startSleeping(member.bed);
            member.bedTicks = 0;
            villager.setNoAi(true); // keeps their own routine from waking them
        } else {
            walkTo(villager, member.bed, 0.5F);
        }
        return true;
    }

    private static void walkTo(Villager villager, BlockPos target, float speed) {
        villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target, speed, 1));
        villager.getBrain().eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
    }

    private static boolean isFreeBed(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof BedBlock) || state.getValue(BedBlock.PART) != BedPart.HEAD) return false;
        if (!state.getValue(BedBlock.OCCUPIED)) return true;
        // A sleeper whose chunk unloaded all at once leaves the bed flagged with nobody in it
        return level.areEntitiesLoaded(new ChunkPos(pos).toLong())
                && level.getEntitiesOfClass(LivingEntity.class, new AABB(pos).inflate(1.0),
                        sleeper -> sleeper.getSleepingPos().filter(pos::equals).isPresent()).isEmpty();
    }

    /** The nearest free bed to the marker that nobody else in the party is heading for. */
    private static BlockPos findBed(ServerLevel level, Trip trip, Trip.Member asking, BlockPos inn) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(inn.offset(-BED_RADIUS, -3, -BED_RADIUS),
                inn.offset(BED_RADIUS, 6, BED_RADIUS))) {
            if (!level.isLoaded(pos) || !isFreeBed(level, pos)) continue;
            double distance = pos.distSqr(inn);
            if (distance >= bestDistance) continue;
            BlockPos candidate = pos.immutable();
            boolean taken = trip.members.stream().anyMatch(m -> m != asking && candidate.equals(m.bed));
            if (!taken) {
                best = candidate;
                bestDistance = distance;
            }
        }
        return best;
    }

    /** A random standing place near the marker. */
    private static BlockPos strollSpot(ServerLevel level, Mob mob, BlockPos inn) {
        for (int attempt = 0; attempt < 8; attempt++) {
            int dx = mob.getRandom().nextInt(2 * STROLL_RADIUS + 1) - STROLL_RADIUS;
            int dz = mob.getRandom().nextInt(2 * STROLL_RADIUS + 1) - STROLL_RADIUS;
            for (int dy = 2; dy >= -3; dy--) {
                BlockPos pos = inn.offset(dx, dy, dz);
                if (level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                        && level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                        && level.getFluidState(pos).isEmpty()) {
                    return pos;
                }
            }
        }
        return mob.blockPosition();
    }
}
