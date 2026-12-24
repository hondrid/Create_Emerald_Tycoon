package com.create.EmeraldTycoon.project;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;

/**
 * A builder is stored as a job assignment that names its Project Block, so it lives in the same place as every
 * other job and each Project Block has its own crew.
 */
public final class BuilderJobs {
    private static final String PREFIX = "builder/";

    private BuilderJobs() {}

    public static ResourceLocation id(BlockPos projectBlock) {
        return ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, PREFIX + projectBlock.asLong());
    }

    public static boolean isBuilder(@Nullable ResourceLocation assignment) {
        return assignment != null
                && assignment.getNamespace().equals(EmeraldTycoonMain.MODID)
                && assignment.getPath().startsWith(PREFIX);
    }
}
