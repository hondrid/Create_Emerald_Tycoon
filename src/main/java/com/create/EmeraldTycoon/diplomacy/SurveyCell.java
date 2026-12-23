package com.create.EmeraldTycoon.diplomacy;

/**
 * What the real world looks like from above on a square of {@value #SIZE} by {@value #SIZE} blocks, packed into
 * a short: the height to stand at, the kind of surface, and whether there is water underneath.
 */
final class SurveyCell {
    static final int SIZE = 2;
    static final int PER_CHUNK = 16 / SIZE;

    static final short UNKNOWN = 0;

    enum Surface {
        UNKNOWN, GROUND, WATER, ICE, PATH, WOOD, STONE;

        /** Something made for walking on, going by its material. Roofs count too, but routes can't get up there. */
        boolean isRoad() {
            return this == PATH || this == WOOD || this == STONE;
        }
    }

    private static final Surface[] SURFACES = Surface.values();
    private static final int LOWEST = -64;
    private static final int HEIGHT_MASK = 0x1FF;
    private static final int SURFACE_SHIFT = 9;
    private static final int SURFACE_MASK = 0xF;
    private static final int BRIDGE = 1 << 13;

    private SurveyCell() {}

    static short of(Surface surface, int height, boolean bridge) {
        int packedHeight = Math.max(0, Math.min(HEIGHT_MASK, height - LOWEST));
        return (short) (packedHeight | surface.ordinal() << SURFACE_SHIFT | (bridge ? BRIDGE : 0));
    }

    static Surface surface(short cell) {
        int index = cell >> SURFACE_SHIFT & SURFACE_MASK;
        return index < SURFACES.length ? SURFACES[index] : Surface.UNKNOWN;
    }

    static int height(short cell) {
        return (cell & HEIGHT_MASK) + LOWEST;
    }

    static boolean isBridge(short cell) {
        return (cell & BRIDGE) != 0;
    }

    static boolean isRoad(short cell) {
        return surface(cell).isRoad();
    }

    /** Reads cells by cell coordinates, i.e. block coordinates divided by {@link #SIZE}. */
    interface Reader {
        short cell(int cellX, int cellZ);

        /** A quick way to skip chunks with nothing built in them. */
        boolean hasRoads(int chunkX, int chunkZ);

        boolean hasBridge(int chunkX, int chunkZ);
    }
}
