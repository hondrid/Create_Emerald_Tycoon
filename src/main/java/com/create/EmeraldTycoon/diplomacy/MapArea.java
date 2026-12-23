package com.create.EmeraldTycoon.diplomacy;

import net.minecraft.core.BlockPos;

/** The land a trip can cross: both villages and a generous margin. The map and its pins stay inside it. */
public record MapArea(int minX, int minZ, int maxX, int maxZ) {
    private static final int MIN_MARGIN = 640;

    public static MapArea between(BlockPos a, BlockPos b) {
        int margin = Math.max(MIN_MARGIN, (int) (Trip.flatDistance(a, b) / 2.0));
        return new MapArea(Math.min(a.getX(), b.getX()) - margin, Math.min(a.getZ(), b.getZ()) - margin,
                Math.max(a.getX(), b.getX()) + margin, Math.max(a.getZ(), b.getZ()) + margin);
    }

    MapArea including(BlockPos pos) {
        return new MapArea(Math.min(minX, pos.getX()), Math.min(minZ, pos.getZ()),
                Math.max(maxX, pos.getX()), Math.max(maxZ, pos.getZ()));
    }

    public boolean contains(double x, double z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    public boolean touches(MapTile.Key tile) {
        return tile.minX() <= maxX && tile.minX() + tile.blocks() > minX
                && tile.minZ() <= maxZ && tile.minZ() + tile.blocks() > minZ;
    }
}
