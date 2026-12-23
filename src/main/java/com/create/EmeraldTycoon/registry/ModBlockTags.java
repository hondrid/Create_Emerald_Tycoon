package com.create.EmeraldTycoon.registry;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;

public final class ModBlockTags {
    /** Funnel-like blocks that take items out of the block they are mounted on. */
    public static final TagKey<Block> EXPORT_FUNNELS = create("export_funnels");
    /** Blocks that pull from the inventory above them (hoppers, chutes). */
    public static final TagKey<Block> EXPORT_PULLERS_BELOW = create("export_pullers_below");
    /** What roads are made of. Bridges are recognised by the water under them, whatever they are made of. */
    public static final TagKey<Block> ROAD_SURFACES = create("road_surfaces");

    private ModBlockTags() {}

    private static TagKey<Block> create(String path) {
        return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, path));
    }
}
