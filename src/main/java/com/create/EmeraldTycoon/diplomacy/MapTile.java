package com.create.EmeraldTycoon.diplomacy;

/**
 * One square of the route map: {@value #SIZE} by {@value #SIZE} pixels, a byte each. At level n a pixel is 2^n
 * blocks across. Knows nothing of Minecraft beyond {@link Source}.
 */
public final class MapTile {
    public static final int SIZE = 64;
    public static final int MIN_LEVEL = 1;
    public static final int MAX_LEVEL = 9;

    /** Heights are slow to work out, so they are only looked up every few pixels and blended in between. */
    private static final int HEIGHT_SPACING = 4;
    private static final int SHADES = 3;
    /** Slopes, in blocks up per block along, from which a pixel is drawn lighter or darker. */
    private static final double SHADED_SLOPE = 0.12;

    /** From this level up, a pixel is several chunks across and only bridges are picked out. */
    private static final int BRIDGES_ONLY_LEVEL = 5;
    /** From this level up, nothing built is shown. */
    private static final int NOTHING_BUILT_LEVEL = 7;

    private MapTile() {}

    public record Key(int level, int x, int z) {
        /** Width in blocks. */
        public int blocks() {
            return SIZE << level;
        }

        public long minX() {
            return (long) x * blocks();
        }

        public long minZ() {
            return (long) z * blocks();
        }
    }

    enum Kind {
        UNKNOWN(0x2A2F36),
        OCEAN(0x3A62B5),
        RIVER(0x4A78CC),
        ICE(0x9DBBEA),
        PLAINS(0x86B25A),
        FOREST(0x4F8A3C),
        DARK_FOREST(0x35632C),
        TAIGA(0x4A7A5C),
        JUNGLE(0x3E9A22),
        SAVANNA(0xAFA856),
        SWAMP(0x5E6B3F),
        DESERT(0xE3D7A0),
        BADLANDS(0xC4703A),
        BEACH(0xE9DDB0),
        HILLS(0x7F9271),
        STONE(0x8F9296),
        SNOW(0xE8EFF2),
        MUSHROOM(0x8E7489),
        CHERRY(0xE3A6C4),
        PATH(0xB98A50),
        WOOD(0x9C6A38),
        MASONRY(0xC9CBD0);

        final int rgb;

        Kind(int rgb) {
            this.rgb = rgb;
        }
    }

    private static final Kind[] KINDS = Kind.values();

    interface Source {
        /** Top of the solid ground, under any water. */
        int height(int x, int z);

        /** What grows at this spot; {@code height} is the approximate ground height. */
        Kind kind(int x, int height, int z);

        int seaLevel();

        /** What has been seen of the real world. */
        SurveyCell.Reader survey();
    }

    static byte[] paint(Source land, Key key) {
        int step = 1 << key.level();
        int baseX = (int) key.minX();
        int baseZ = (int) key.minZ();

        // One extra point before the tile, for shading its first row and column, and one after it
        int points = SIZE / HEIGHT_SPACING + 2;
        int[][] heights = new int[points][points];
        for (int i = 0; i < points; i++) {
            for (int j = 0; j < points; j++) {
                heights[i][j] = land.height(baseX + (i - 1) * HEIGHT_SPACING * step,
                        baseZ + (j - 1) * HEIGHT_SPACING * step);
            }
        }

        byte[] pixels = new byte[SIZE * SIZE];
        for (int pz = 0; pz < SIZE; pz++) {
            for (int px = 0; px < SIZE; px++) {
                double height = blend(heights, px, pz);
                int depth = (int) Math.ceil(land.seaLevel() - height);
                int x = baseX + px * step;
                int z = baseZ + pz * step;
                Kind kind = land.kind(x, (int) height, z);
                switch (SurveyCell.surface(land.survey().cell(Math.floorDiv(x + step / 2, SurveyCell.SIZE),
                        Math.floorDiv(z + step / 2, SurveyCell.SIZE)))) {
                    case GROUND -> kind = kind == Kind.OCEAN || kind == Kind.RIVER ? Kind.PLAINS : kind;
                    case WATER -> kind = kind == Kind.OCEAN ? kind : Kind.RIVER;
                    case ICE -> kind = Kind.ICE;
                    default -> {
                        // Not seen yet, or something built that is drawn over it below
                        if (kind == Kind.OCEAN && depth <= 0) kind = Kind.PLAINS; // an island
                        if (depth >= 2 && kind != Kind.OCEAN && kind != Kind.RIVER && kind != Kind.ICE) {
                            kind = Kind.RIVER;
                        }
                    }
                }
                Kind built = built(land.survey(), key.level(), x, z);

                int shade = 1;
                if (built != null) {
                    kind = built;
                    shade = 2;
                } else if (kind == Kind.OCEAN || kind == Kind.RIVER) {
                    shade = depth > 22 ? 0 : depth > 9 ? 1 : 2;
                } else if (kind != Kind.ICE) {
                    // Lit from the north-west, like most maps
                    double slope = (height - blend(heights, px - 1, pz - 1)) / step;
                    shade = slope > SHADED_SLOPE ? 2 : slope < -SHADED_SLOPE ? 0 : 1;
                }
                pixels[pz * SIZE + px] = (byte) (kind.ordinal() * SHADES + shade);
            }
        }
        return pixels;
    }

    /** The road or bridge to draw at a pixel, or null. One is drawn even if it is narrower than the pixel. */
    private static Kind built(SurveyCell.Reader survey, int level, int x, int z) {
        if (level >= NOTHING_BUILT_LEVEL) return null;
        int step = 1 << level;
        int chunkX = Math.floorDiv(x, 16), chunkZ = Math.floorDiv(z, 16);
        if (level >= BRIDGES_ONLY_LEVEL) {
            for (int i = 0; i < step / 16; i++) {
                for (int j = 0; j < step / 16; j++) {
                    if (survey.hasBridge(chunkX + i, chunkZ + j)) return Kind.MASONRY;
                }
            }
            return null;
        }
        if (!survey.hasRoads(chunkX, chunkZ)) return null;
        Kind found = null;
        for (int i = 0; i < step / SurveyCell.SIZE; i++) {
            for (int j = 0; j < step / SurveyCell.SIZE; j++) {
                short cell = survey.cell(Math.floorDiv(x, SurveyCell.SIZE) + i, Math.floorDiv(z, SurveyCell.SIZE) + j);
                if (!SurveyCell.isRoad(cell)) continue;
                Kind material = switch (SurveyCell.surface(cell)) {
                    case PATH -> Kind.PATH;
                    case WOOD -> Kind.WOOD;
                    default -> Kind.MASONRY;
                };
                if (SurveyCell.isBridge(cell)) return material;
                if (found == null) found = material;
            }
        }
        return found;
    }

    private static double blend(int[][] heights, int px, int pz) {
        int shiftedX = px + HEIGHT_SPACING;
        int shiftedZ = pz + HEIGHT_SPACING;
        int i = shiftedX / HEIGHT_SPACING;
        int j = shiftedZ / HEIGHT_SPACING;
        double fx = (shiftedX % HEIGHT_SPACING) / (double) HEIGHT_SPACING;
        double fz = (shiftedZ % HEIGHT_SPACING) / (double) HEIGHT_SPACING;
        double north = heights[i][j] + (heights[i + 1][j] - heights[i][j]) * fx;
        double south = heights[i][j + 1] + (heights[i + 1][j + 1] - heights[i][j + 1]) * fx;
        return north + (south - north) * fz;
    }

    /** The colour of a pixel as 0xRRGGBB. */
    public static int color(byte pixel) {
        int index = pixel & 0xFF;
        Kind kind = index / SHADES < KINDS.length ? KINDS[index / SHADES] : Kind.UNKNOWN;
        int percent = switch (index % SHADES) {
            case 0 -> 82;
            case 1 -> 92;
            default -> 100;
        };
        int r = (kind.rgb >> 16 & 0xFF) * percent / 100;
        int g = (kind.rgb >> 8 & 0xFF) * percent / 100;
        int b = (kind.rgb & 0xFF) * percent / 100;
        return r << 16 | g << 8 | b;
    }
}
