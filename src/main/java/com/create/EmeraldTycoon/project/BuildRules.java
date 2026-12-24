package com.create.EmeraldTycoon.project;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;

import javax.annotation.Nullable;

/** What villagers may place, what it costs, and what they may clear out of the way. */
public final class BuildRules {
    private BuildRules() {}

    public record Cost(Item item, int count) {}

    /** The second block of a door, bed or tall plant. It is placed, and paid for, with the first. */
    public static boolean isSecondHalf(BlockState state) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
            return state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER;
        }
        return state.hasProperty(BlockStateProperties.BED_PART)
                && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD;
    }

    /** Where the second half goes, or null for a one-block build. */
    @Nullable
    public static BlockPos secondPos(BlockState state, BlockPos pos) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
            return pos.above();
        }
        if (state.getBlock() instanceof BedBlock) {
            Direction facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
            return pos.relative(facing);
        }
        return null;
    }

    public static BlockState secondState(BlockState state) {
        if (state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
            return state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
        }
        return state.setValue(BlockStateProperties.BED_PART, BedPart.HEAD);
    }

    /** The items a block takes from village stock, or null if villagers can't build it at all. */
    @Nullable
    public static Cost cost(BlockState state) {
        Block block = state.getBlock();
        if (block.defaultDestroyTime() < 0.0f || block instanceof GameMasterBlock
                || block == Blocks.SPAWNER || block == Blocks.TRIAL_SPAWNER || block == Blocks.VAULT
                || block == Blocks.BUDDING_AMETHYST || block == Blocks.REINFORCED_DEEPSLATE) {
            return null;
        }
        Item item = block == Blocks.FARMLAND || block == Blocks.DIRT_PATH ? Items.DIRT : block.asItem();
        if (item == Items.AIR) {
            return null; // fluids, fire, piston heads, potted plants...
        }
        int count = 1;
        if (state.hasProperty(BlockStateProperties.SLAB_TYPE)
                && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE) {
            count = 2;
        } else if (block instanceof CandleBlock) {
            count = state.getValue(CandleBlock.CANDLES);
        } else if (block instanceof SeaPickleBlock) {
            count = state.getValue(SeaPickleBlock.PICKLES);
        } else if (block instanceof TurtleEggBlock) {
            count = state.getValue(TurtleEggBlock.EGGS);
        } else if (block instanceof PinkPetalsBlock) {
            count = state.getValue(PinkPetalsBlock.AMOUNT);
        } else if (block instanceof SnowLayerBlock) {
            count = state.getValue(SnowLayerBlock.LAYERS);
        } else if (block instanceof MultifaceBlock) {
            count = Math.max(1, MultifaceBlock.availableFaces(state).size());
        }
        return new Cost(item, count);
    }

    /** Strips anything a schematic could use to hand out free contents, water or growth. */
    public static BlockState sanitize(BlockState state) {
        if (state.getBlock() instanceof AbstractCauldronBlock) {
            return Blocks.CAULDRON.defaultBlockState();
        }
        for (Property<?> property : state.getProperties()) {
            String name = property.getName();
            if (property instanceof BooleanProperty flag) {
                if (name.equals("waterlogged") || name.equals("extended") || name.equals("occupied")
                        || name.startsWith("has_") || name.endsWith("_occupied")
                        || (name.equals("lit") && state.getBlock() instanceof AbstractFurnaceBlock)) {
                    state = state.setValue(flag, false);
                }
            } else if (property instanceof IntegerProperty number) {
                if (name.equals("age") || name.equals("stage") || name.equals("moisture") || name.equals("bites")
                        || name.equals("charges") || name.equals("honey_level") || name.equals("level")) {
                    state = state.setValue(number, number.getPossibleValues().stream().min(Integer::compare).orElseThrow());
                }
            }
        }
        return state;
    }

    /** Villagers only add blocks. Air, grass, snow layers and flowers are all they will build over. */
    public static boolean isClearable(BlockState state) {
        return state.isAir()
                || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)
                || state.is(Blocks.FERN) || state.is(Blocks.LARGE_FERN) || state.is(Blocks.DEAD_BUSH)
                || state.is(Blocks.SNOW)
                || state.is(BlockTags.SMALL_FLOWERS)
                || state.is(Blocks.SUNFLOWER) || state.is(Blocks.LILAC)
                || state.is(Blocks.ROSE_BUSH) || state.is(Blocks.PEONY);
    }
}
