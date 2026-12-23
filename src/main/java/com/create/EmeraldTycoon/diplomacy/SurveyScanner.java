package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.diplomacy.SurveyCell.Surface;
import com.create.EmeraldTycoon.registry.ModBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Works out the {@link SurveyCell}s of a loaded chunk. */
final class SurveyScanner {
    /** Trees are looked through, down to this far. */
    private static final int MAX_TREE = 48;
    /** A bridge deck is at most this thick, and at most this high above the water. */
    private static final int MAX_DECK = 4;
    private static final int MAX_BRIDGE_HEIGHT = 48;

    private SurveyScanner() {}

    static short[] scan(LevelChunk chunk) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        short[] cells = new short[SurveyCell.PER_CHUNK * SurveyCell.PER_CHUNK];
        for (int i = 0; i < cells.length; i++) {
            cells[i] = scanCell(chunk, pos, i % SurveyCell.PER_CHUNK, i / SurveyCell.PER_CHUNK);
        }
        return cells;
    }

    /** One value for four columns. A road wins, so that narrow ones don't get lost between their edges. */
    private static short scanCell(LevelChunk chunk, BlockPos.MutableBlockPos pos, int cellX, int cellZ) {
        short road = SurveyCell.UNKNOWN, water = SurveyCell.UNKNOWN, land = SurveyCell.UNKNOWN;
        int wet = 0;
        for (int i = 0; i < SurveyCell.SIZE * SurveyCell.SIZE; i++) {
            int x = chunk.getPos().getMinBlockX() + cellX * SurveyCell.SIZE + i % SurveyCell.SIZE;
            int z = chunk.getPos().getMinBlockZ() + cellZ * SurveyCell.SIZE + i / SurveyCell.SIZE;
            short column = scanColumn(chunk, pos, x, z);
            Surface surface = SurveyCell.surface(column);
            if (surface.isRoad()) {
                road = lower(road, column);
            } else if (surface == Surface.WATER) {
                water = lower(water, column);
                wet++;
            } else if (surface != Surface.UNKNOWN) {
                land = lower(land, column);
            }
        }
        if (road != SurveyCell.UNKNOWN) return road;
        return wet >= 2 || land == SurveyCell.UNKNOWN ? water : land;
    }

    private static short lower(short a, short b) {
        return a == SurveyCell.UNKNOWN || SurveyCell.height(b) < SurveyCell.height(a) ? b : a;
    }

    private static short scanColumn(LevelChunk chunk, BlockPos.MutableBlockPos pos, int x, int z) {
        int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        int lowest = chunk.getMinBuildHeight();
        if (y < lowest) return SurveyCell.UNKNOWN;
        BlockState state = chunk.getBlockState(pos.set(x, y, z));

        if (state.is(BlockTags.LOGS) && !isDeck(chunk, pos, x, y, z)) {
            // A tree: what counts is the ground it stands on
            int bottom = Math.max(lowest, y - MAX_TREE);
            while (y > bottom && (state.isAir() || state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES))) {
                state = chunk.getBlockState(pos.set(x, --y, z));
            }
        }
        if (!state.getFluidState().isEmpty() && !state.blocksMotion()) {
            int floor = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z) + 1;
            return SurveyCell.of(Surface.WATER, Math.min(floor, y), false);
        }
        if (state.is(BlockTags.ICE)) return SurveyCell.of(Surface.ICE, y + 1, false);

        boolean bridge = !state.is(Blocks.MANGROVE_ROOTS) && isOverWater(chunk, pos, x, y, z);
        if (bridge || state.is(ModBlockTags.ROAD_SURFACES)) {
            return SurveyCell.of(material(state), y + 1, bridge);
        }
        return SurveyCell.of(Surface.GROUND, y + 1, false);
    }

    /** True for logs laid as a floor, with nothing growing over them and nothing right underneath. */
    private static boolean isDeck(LevelChunk chunk, BlockPos.MutableBlockPos pos, int x, int y, int z) {
        if (chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) > y + 1) return false;
        BlockState below = chunk.getBlockState(pos.set(x, y - 1, z));
        return below.isAir() || !below.getFluidState().isEmpty();
    }

    private static boolean isOverWater(LevelChunk chunk, BlockPos.MutableBlockPos pos, int x, int y, int z) {
        int lowest = Math.max(chunk.getMinBuildHeight(), y - MAX_DECK - MAX_BRIDGE_HEIGHT);
        int below = y - 1;
        BlockState state = chunk.getBlockState(pos.set(x, below, z));
        while (state.blocksMotion()) {
            if (y - below >= MAX_DECK || below <= lowest) return false; // solid ground
            state = chunk.getBlockState(pos.set(x, --below, z));
        }
        while (state.getFluidState().isEmpty()) {
            if (state.blocksMotion() || below <= lowest) return false;
            state = chunk.getBlockState(pos.set(x, --below, z));
        }
        return true;
    }

    private static Surface material(BlockState state) {
        if (state.is(Blocks.DIRT_PATH)) return Surface.PATH;
        return state.is(BlockTags.PLANKS) || state.is(BlockTags.WOODEN_SLABS) || state.is(BlockTags.WOODEN_STAIRS)
                || state.is(BlockTags.LOGS) ? Surface.WOOD : Surface.STONE;
    }
}
