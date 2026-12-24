package com.create.EmeraldTycoon.project;

import com.create.EmeraldTycoon.economy.VillageEconomy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.shapes.CollisionContext;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One queued build. The block list is copied out of the schematic when it is added, so later changes to the file
 * (Create deletes old uploads) don't affect it.
 */
public class Project {
    public record Entry(BlockPos pos, BlockState state) {}

    public enum Outcome { PLACED, MISSING_MATERIAL, BLOCKED, COMPLETE }

    public record Step(Outcome outcome, @Nullable BlockPos pos, @Nullable BlockState state) {}

    /** One item the rest of the build still needs, and how much of it the village holds. */
    public record Material(Item item, int need, int have) {
        public int shortBy() {
            return Math.max(0, need - have);
        }
    }

    /** {@code materials} lists what is left to place, the largest shortages first. */
    public record Summary(int placed, int total, int obstructed, List<Material> materials) {}

    private final UUID id;
    private final ItemStack schematic;
    private final String name;
    private final List<Entry> plan;
    private final int skipped;
    private boolean complete;
    @Nullable
    private BoundingBox bounds;

    public Project(UUID id, ItemStack schematic, String name, List<Entry> plan, int skipped) {
        this.id = id;
        this.schematic = schematic;
        this.name = name;
        this.plan = plan;
        this.skipped = skipped;
    }

    public UUID id() { return id; }
    public ItemStack schematic() { return schematic; }
    public String name() { return name; }
    public int skipped() { return skipped; }
    public boolean complete() { return complete; }

    /**
     * Places the next block that can go in right now. If village stock can't pay for that block the project
     * stops there; it doesn't skip ahead to cheaper blocks.
     * With {@code preview} nothing is placed or paid for; PLACED then means it could be.
     */
    public Step placeNext(ServerLevel level, VillageEconomy economy, boolean preview) {
        if (complete) return new Step(Outcome.COMPLETE, null, null);
        boolean unfinished = false;
        for (Entry entry : plan) {
            BlockPos pos = entry.pos();
            if (!level.isLoaded(pos)) {
                unfinished = true;
                continue;
            }
            // Same block already there (placed by us or by hand) counts as done
            if (level.getBlockState(pos).is(entry.state().getBlock())) continue;
            unfinished = true;

            BlockState state = entry.state();
            BlockPos second = BuildRules.secondPos(state, pos);
            if (!BuildRules.isClearable(level.getBlockState(pos))) continue;
            if (second != null && (!level.isLoaded(second) || !BuildRules.isClearable(level.getBlockState(second)))) {
                continue;
            }
            if (second == null && !(state.getBlock() instanceof ChestBlock)) {
                state = Block.updateFromNeighbourShapes(state, level, pos); // fences, walls, stairs
            }
            // Waits for its support, or for whoever is standing there to move
            if (state.isAir() || !state.canSurvive(level, pos)) continue;
            if (state.getBlock() instanceof FallingBlock && FallingBlock.isFree(level.getBlockState(pos.below()))) {
                continue;
            }
            if (!level.isUnobstructed(state, pos, CollisionContext.empty())) continue;

            BuildRules.Cost cost = BuildRules.cost(entry.state());
            if (cost == null) continue;
            ResourceLocation item = BuiltInRegistries.ITEM.getKey(cost.item());
            if (economy.getItemStock(item) < cost.count()) {
                return new Step(Outcome.MISSING_MATERIAL, pos, state);
            }
            if (preview) return new Step(Outcome.PLACED, pos, state);
            economy.removeItemStock(item, cost.count());
            place(level, pos, state, second);
            complete = plan.stream().allMatch(e -> level.isLoaded(e.pos())
                    && level.getBlockState(e.pos()).is(e.state().getBlock()));
            return new Step(Outcome.PLACED, pos, state);
        }
        if (unfinished) return new Step(Outcome.BLOCKED, null, null);
        complete = true;
        return new Step(Outcome.COMPLETE, null, null);
    }

    private static void place(ServerLevel level, BlockPos pos, BlockState state, @Nullable BlockPos second) {
        clear(level, pos);
        if (second == null) {
            level.setBlock(pos, state, Block.UPDATE_ALL);
        } else {
            clear(level, second);
            level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(second, BuildRules.secondState(state), Block.UPDATE_ALL);
        }
    }

    /** Removes both halves of a tall plant, so none is left floating. */
    private static void clear(ServerLevel level, BlockPos pos) {
        BlockState old = level.getBlockState(pos);
        if (old.isAir()) return;
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        if (old.getBlock() instanceof DoublePlantBlock) {
            BlockPos other = old.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.LOWER
                    ? pos.above() : pos.below();
            if (level.getBlockState(other).is(old.getBlock())) {
                level.setBlock(other, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), flags);
            }
        }
        level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), flags);
    }

    public Summary summarize(ServerLevel level, VillageEconomy economy) {
        if (complete) return new Summary(plan.size(), plan.size(), 0, List.of());
        int placed = 0;
        int obstructed = 0;
        Map<Item, Integer> needed = new LinkedHashMap<>();
        for (Entry entry : plan) {
            if (level.isLoaded(entry.pos())) {
                BlockState there = level.getBlockState(entry.pos());
                if (there.is(entry.state().getBlock())) {
                    placed++;
                    continue;
                }
                if (!BuildRules.isClearable(there)) {
                    obstructed++;
                    continue;
                }
            }
            BuildRules.Cost cost = BuildRules.cost(entry.state());
            if (cost != null) needed.merge(cost.item(), cost.count(), Integer::sum);
        }
        List<Material> materials = needed.entrySet().stream()
                .map(e -> new Material(e.getKey(), e.getValue(),
                        economy.getItemStock(BuiltInRegistries.ITEM.getKey(e.getKey()))))
                .sorted(Comparator.comparingInt(Material::shortBy).thenComparingInt(Material::need).reversed())
                .toList();
        return new Summary(placed, plan.size(), obstructed, materials);
    }

    /** The box around the whole structure. */
    public BoundingBox bounds() {
        if (bounds == null) {
            bounds = BoundingBox.encapsulatingPositions(plan.stream().map(Entry::pos).toList()).orElseThrow();
        }
        return bounds;
    }

    public CompoundTag save(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Id", id);
        tag.put("Schematic", schematic.saveOptional(registries));
        tag.putString("Name", name);
        tag.putInt("Skipped", skipped);
        tag.putBoolean("Complete", complete);

        Map<BlockState, Integer> palette = new LinkedHashMap<>();
        long[] positions = new long[plan.size()];
        int[] states = new int[plan.size()];
        for (int i = 0; i < plan.size(); i++) {
            positions[i] = plan.get(i).pos().asLong();
            states[i] = palette.computeIfAbsent(plan.get(i).state(), s -> palette.size());
        }
        ListTag paletteTag = new ListTag();
        palette.keySet().forEach(state -> paletteTag.add(NbtUtils.writeBlockState(state)));
        tag.put("Palette", paletteTag);
        tag.putLongArray("Positions", positions);
        tag.putIntArray("States", states);
        return tag;
    }

    public static Project load(CompoundTag tag, HolderLookup.Provider registries) {
        HolderGetter<Block> blocks = registries.lookupOrThrow(Registries.BLOCK);
        ListTag paletteTag = tag.getList("Palette", Tag.TAG_COMPOUND);
        List<BlockState> palette = new ArrayList<>();
        for (int i = 0; i < paletteTag.size(); i++) {
            palette.add(NbtUtils.readBlockState(blocks, paletteTag.getCompound(i)));
        }
        long[] positions = tag.getLongArray("Positions");
        int[] states = tag.getIntArray("States");
        List<Entry> plan = new ArrayList<>(positions.length);
        for (int i = 0; i < Math.min(positions.length, states.length); i++) {
            BlockState state = palette.get(states[i]);
            if (!state.isAir()) plan.add(new Entry(BlockPos.of(positions[i]), state));
        }
        Project project = new Project(tag.getUUID("Id"),
                ItemStack.parseOptional(registries, tag.getCompound("Schematic")),
                tag.getString("Name"), plan, tag.getInt("Skipped"));
        project.complete = tag.getBoolean("Complete");
        return project;
    }

    /** True if every block of the plan is within the village. */
    public static boolean fitsVillage(List<Entry> plan, ServerLevel level, BlockPos center, double radius) {
        for (Entry entry : plan) {
            BlockPos second = BuildRules.secondPos(entry.state(), entry.pos());
            for (BlockPos pos : second == null ? List.of(entry.pos()) : List.of(entry.pos(), second)) {
                if (Math.abs(pos.getX() - center.getX()) > radius
                        || Math.abs(pos.getY() - center.getY()) > radius
                        || Math.abs(pos.getZ() - center.getZ()) > radius
                        || level.isOutsideBuildHeight(pos)) {
                    return false;
                }
            }
        }
        return true;
    }
}
