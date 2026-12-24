package com.create.EmeraldTycoon.project;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.neoforged.fml.loading.FMLPaths;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Turns a placed Create schematic into a list of blocks in the world.
 *
 * Create's item data is looked up by id and the file is read directly, so this needs no Create classes and the
 * mod still runs without Create.
 */
public final class SchematicReader {
    private static final long MAX_NBT_BYTES = 64L * 1024 * 1024;

    private SchematicReader() {}

    /** {@code error} is null on success. {@code skipped} counts blocks villagers can't build. */
    public record Result(@Nullable String error, String name, List<Project.Entry> plan, int skipped) {
        static Result fail(String error) {
            return new Result(error, "", List.of(), 0);
        }
    }

    public static boolean isSchematic(ItemStack stack) {
        return !stack.isEmpty() && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("create:schematic");
    }

    public static Result read(ServerLevel level, ItemStack stack, int maxBlocks) {
        if (!isSchematic(stack)) {
            return Result.fail("That isn't a Create schematic.");
        }
        String owner = component(stack, "schematic_owner", String.class);
        String file = component(stack, "schematic_file", String.class);
        BlockPos anchor = component(stack, "schematic_anchor", BlockPos.class);
        if (!Boolean.TRUE.equals(component(stack, "schematic_deployed", Boolean.class)) || anchor == null) {
            return Result.fail("Position the schematic in the world first.");
        }
        if (owner == null || file == null || !file.endsWith(".nbt")) {
            return Result.fail("That schematic is empty.");
        }
        Rotation rotation = component(stack, "schematic_rotation", Rotation.class);
        Mirror mirror = component(stack, "schematic_mirror", Mirror.class);
        if (rotation == null) rotation = Rotation.NONE;
        if (mirror == null) mirror = Mirror.NONE;

        Path base = FMLPaths.GAMEDIR.get().resolve("schematics").resolve("uploaded").toAbsolutePath().normalize();
        Path path = base.resolve(owner).resolve(file).normalize();
        if (!path.startsWith(base) || !Files.isRegularFile(path)) {
            return Result.fail("The server doesn't have that schematic's file. Make it at a Schematic Table.");
        }

        CompoundTag root;
        try {
            root = NbtIo.readCompressed(path, NbtAccounter.create(MAX_NBT_BYTES));
        } catch (IOException | RuntimeException e) {
            EmeraldTycoonMain.LOGGER.warn("Could not read schematic {}", path, e);
            return Result.fail("That schematic file couldn't be read.");
        }

        HolderGetter<Block> blocks = level.holderLookup(Registries.BLOCK);
        ListTag paletteTag = root.contains("palettes", Tag.TAG_LIST)
                ? root.getList("palettes", Tag.TAG_LIST).getList(0)
                : root.getList("palette", Tag.TAG_COMPOUND);
        List<BlockState> palette = new ArrayList<>(paletteTag.size());
        for (int i = 0; i < paletteTag.size(); i++) {
            palette.add(NbtUtils.readBlockState(blocks, paletteTag.getCompound(i)));
        }

        StructurePlaceSettings settings = new StructurePlaceSettings().setMirror(mirror).setRotation(rotation);
        ListTag blockList = root.getList("blocks", Tag.TAG_COMPOUND);
        List<Project.Entry> plan = new ArrayList<>();
        int skipped = 0;
        for (int i = 0; i < blockList.size(); i++) {
            CompoundTag block = blockList.getCompound(i);
            int index = block.getInt("state");
            if (index < 0 || index >= palette.size()) continue;
            BlockState state = palette.get(index);
            if (state.isAir() || state.is(Blocks.STRUCTURE_VOID) || BuildRules.isSecondHalf(state)) continue;

            // Block entity data ("nbt") is deliberately never read: no free chest contents
            state = BuildRules.sanitize(state.mirror(mirror).rotate(rotation));
            if (BuildRules.cost(state) == null) {
                skipped++;
                continue;
            }
            ListTag p = block.getList("pos", Tag.TAG_INT);
            BlockPos local = new BlockPos(p.getInt(0), p.getInt(1), p.getInt(2));
            plan.add(new Project.Entry(StructureTemplate.calculateRelativePosition(settings, local).offset(anchor), state));
            if (plan.size() > maxBlocks) {
                return Result.fail("Too big: a project can have at most " + maxBlocks + " blocks.");
            }
        }
        if (plan.isEmpty()) {
            return Result.fail("There is nothing in it that villagers can build.");
        }
        // Bottom up
        plan.sort(Comparator.<Project.Entry>comparingInt(e -> e.pos().getY())
                .thenComparingInt(e -> e.pos().getX())
                .thenComparingInt(e -> e.pos().getZ()));
        return new Result(null, file.substring(0, file.length() - 4), plan, skipped);
    }

    @Nullable
    private static <T> T component(ItemStack stack, String path, Class<T> type) {
        DataComponentType<?> component = BuiltInRegistries.DATA_COMPONENT_TYPE
                .get(ResourceLocation.fromNamespaceAndPath("create", path));
        if (component == null) return null;
        Object value = stack.get(component);
        return type.isInstance(value) ? type.cast(value) : null;
    }
}
