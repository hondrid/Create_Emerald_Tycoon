package com.create.EmeraldTycoon.project;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Gathers a Project Block's crew around the structure. Not saved; it is rebuilt from the crew as needed. */
public final class BuildSite {
    /** A builder this close (blocks, sideways) to their spot is at work. */
    private static final double AT_WORK = 3.5;

    private final Map<UUID, BlockPos> spots = new HashMap<>();
    private final Map<UUID, Villager> held = new HashMap<>();
    private BlockPos anchor;

    /**
     * Keeps the crew beside the structure, on the side nearest the next block. Call at least every second.
     *
     * @return how many builders have arrived
     */
    public int gather(ServerLevel level, List<Villager> crew, Project project, BlockPos next) {
        // Someone taken off the project goes back to their routine
        held.entrySet().removeIf(entry -> {
            if (crew.contains(entry.getValue())) return false;
            BuilderHold.release(level, entry.getValue());
            spots.remove(entry.getKey());
            return true;
        });

        // Only move when the work has moved, so they aren't forever shuffling
        boolean newcomers = crew.stream().anyMatch(v -> !spots.containsKey(v.getUUID()));
        if (anchor == null || !anchor.closerThan(next, 6.0) || newcomers) {
            anchor = next.immutable();
            assignSpots(level, crew, project.bounds());
        }

        int arrived = 0;
        for (Villager villager : crew) {
            BlockPos spot = spots.get(villager.getUUID());
            if (spot == null || !BuilderHold.hold(level, villager, spot, next)) continue;
            held.put(villager.getUUID(), villager);
            double dx = villager.getX() - (spot.getX() + 0.5);
            double dz = villager.getZ() - (spot.getZ() + 0.5);
            if (dx * dx + dz * dz <= AT_WORK * AT_WORK) {
                arrived++;
                if (level.random.nextInt(12) == 0) villager.playWorkSound();
            }
        }
        return arrived;
    }

    public void release(ServerLevel level) {
        held.values().forEach(villager -> BuilderHold.release(level, villager));
        held.clear();
        spots.clear();
        anchor = null;
    }

    /** A spot each, just outside the walls so nobody is ever in the way of a block. */
    private void assignSpots(ServerLevel level, List<Villager> crew, BoundingBox box) {
        List<BlockPos> open = new ArrayList<>();
        for (int margin = 1; margin <= 3 && open.size() < crew.size() * 2; margin++) {
            for (int x = box.minX() - margin; x <= box.maxX() + margin; x++) {
                for (int z = box.minZ() - margin; z <= box.maxZ() + margin; z++) {
                    boolean onRing = x == box.minX() - margin || x == box.maxX() + margin
                            || z == box.minZ() - margin || z == box.maxZ() + margin;
                    if (!onRing) continue;
                    // Ground height, searched from above the base so a basement doesn't hide it
                    for (int y = box.minY() + 8; y >= box.minY() - 3; y--) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if (canStand(level, pos)) {
                            open.add(pos);
                            break;
                        }
                    }
                }
            }
        }
        open.sort(Comparator.comparingDouble(pos -> pos.distSqr(anchor)));

        spots.clear();
        for (Villager villager : crew) {
            if (open.isEmpty()) break;
            // Prefer a spot with some elbow room; in a tight place take whatever is left
            BlockPos choice = open.stream()
                    .filter(pos -> spots.values().stream().noneMatch(taken -> taken.closerThan(pos, 1.8)))
                    .findFirst().orElse(open.get(0));
            open.remove(choice);
            spots.put(villager.getUUID(), choice);
        }
    }

    private static boolean canStand(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) return false;
        BlockState floor = level.getBlockState(pos.below());
        return floor.isFaceSturdy(level, pos.below(), Direction.UP) && isOpen(level, pos) && isOpen(level, pos.above());
    }

    private static boolean isOpen(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty() && state.getFluidState().isEmpty();
    }
}
