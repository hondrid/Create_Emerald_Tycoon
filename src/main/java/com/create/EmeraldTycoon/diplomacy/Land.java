package com.create.EmeraldTycoon.diplomacy;

import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.neoforged.neoforge.common.Tags;

import java.util.HashMap;
import java.util.Map;

/**
 * The Overworld's land: as it really is where the {@link Survey} has seen it, and otherwise as the world generator
 * makes it. Neither loads or generates chunks. Can be read off the server thread, as world generation itself does,
 * but each instance only by one thread at a time.
 */
final class Land implements RouteSearch.Terrain, MapTile.Source {
    private static final double OCEAN_EFFORT = 11.0;
    private static final double WATER_EFFORT = 6.0;
    private static final double SHALLOWS_EFFORT = 1.5;
    private static final double ICE_EFFORT = 0.3;

    private final ServerLevel level;
    private final ChunkGenerator generator;
    private final RandomState random;
    private final int seaLevel;
    private final SurveyCell.Reader survey;
    private final Map<Holder<Biome>, MapTile.Kind> kinds = new HashMap<>();

    Land(ServerLevel level) {
        this.level = level;
        this.generator = level.getChunkSource().getGenerator();
        this.random = level.getChunkSource().randomState();
        this.seaLevel = generator.getSeaLevel();
        this.survey = Survey.of(level.getServer()).reader();
    }

    @Override
    public SurveyCell.Reader survey() {
        return survey;
    }

    private short seen(int x, int z) {
        return survey.cell(Math.floorDiv(x, SurveyCell.SIZE), Math.floorDiv(z, SurveyCell.SIZE));
    }

    private Holder<Biome> biome(int x, int y, int z) {
        return generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y),
                QuartPos.fromBlock(z), random.sampler());
    }

    /** The first free block above solid ground, ignoring water. As generated, which is close enough for shading. */
    @Override
    public int height(int x, int z) {
        return generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
    }

    @Override
    public int seaLevel() {
        return seaLevel;
    }

    // ------------------------------------------------------------------ for routes

    @Override
    public RouteSearch.Ground at(int x, int z) {
        short seen = seen(x, z);
        switch (SurveyCell.surface(seen)) {
            case GROUND -> {
                int height = SurveyCell.height(seen);
                return new RouteSearch.Ground(height, effort(biome(x, height, z)), false);
            }
            case ICE -> {
                return new RouteSearch.Ground(SurveyCell.height(seen), ICE_EFFORT, false);
            }
            case WATER -> {
                boolean ocean = biome(x, seaLevel, z).is(BiomeTags.IS_OCEAN);
                return new RouteSearch.Ground(SurveyCell.height(seen), ocean ? OCEAN_EFFORT : WATER_EFFORT, true);
            }
            default -> {
                // Not seen yet, or something built: roads have their own network, so what counts here is the land
            }
        }
        int height = height(x, z);
        int depth = seaLevel - height;
        Holder<Biome> biome = biome(x, Math.max(height, seaLevel), z);
        if (depth >= 2) {
            return new RouteSearch.Ground(height, biome.is(BiomeTags.IS_OCEAN) ? OCEAN_EFFORT : WATER_EFFORT, true);
        }
        return new RouteSearch.Ground(height, (depth == 1 ? SHALLOWS_EFFORT : 0.0) + effort(biome), false);
    }

    @Override
    public boolean isWater(int x, int z) {
        short seen = seen(x, z);
        if (seen != SurveyCell.UNKNOWN) {
            return SurveyCell.surface(seen) == SurveyCell.Surface.WATER || SurveyCell.isBridge(seen);
        }
        Holder<Biome> biome = biome(x, seaLevel, z);
        return biome.is(BiomeTags.IS_RIVER) || biome.is(BiomeTags.IS_OCEAN);
    }

    private static double effort(Holder<Biome> biome) {
        if (biome.is(Biomes.SWAMP) || biome.is(Biomes.MANGROVE_SWAMP)) return 1.5;
        if (biome.is(Biomes.GROVE) || biome.is(Biomes.SNOWY_SLOPES)) return 1.0; // powder snow
        if (biome.is(BiomeTags.IS_JUNGLE)) return 0.6;
        if (biome.is(BiomeTags.IS_MOUNTAIN)) return 0.5;
        if (biome.is(Biomes.DARK_FOREST)) return 0.3;
        return 0.0;
    }

    // ------------------------------------------------------------------ for the map

    @Override
    public MapTile.Kind kind(int x, int height, int z) {
        return kinds.computeIfAbsent(biome(x, Math.max(height, seaLevel), z), Land::kindOf);
    }

    /** Goes by tags where possible, so that biomes from other mods get a fitting colour too. */
    private static MapTile.Kind kindOf(Holder<Biome> biome) {
        boolean cold = biome.is(Tags.Biomes.IS_SNOWY) || biome.is(Tags.Biomes.IS_ICY);
        if (biome.is(BiomeTags.IS_OCEAN)) return cold ? MapTile.Kind.ICE : MapTile.Kind.OCEAN;
        if (biome.is(BiomeTags.IS_RIVER)) return cold ? MapTile.Kind.ICE : MapTile.Kind.RIVER;
        if (biome.is(Tags.Biomes.IS_MUSHROOM)) return MapTile.Kind.MUSHROOM;
        if (biome.is(Biomes.CHERRY_GROVE)) return MapTile.Kind.CHERRY;
        if (biome.is(Biomes.MEADOW)) return MapTile.Kind.PLAINS;
        if (cold) return MapTile.Kind.SNOW;
        if (biome.is(BiomeTags.IS_BEACH)) return MapTile.Kind.BEACH;
        if (biome.is(BiomeTags.IS_BADLANDS)) return MapTile.Kind.BADLANDS;
        if (biome.is(Tags.Biomes.IS_DESERT)) return MapTile.Kind.DESERT;
        if (biome.is(Tags.Biomes.IS_SWAMP)) return MapTile.Kind.SWAMP;
        if (biome.is(BiomeTags.IS_SAVANNA)) return MapTile.Kind.SAVANNA;
        if (biome.is(BiomeTags.IS_JUNGLE)) return MapTile.Kind.JUNGLE;
        if (biome.is(BiomeTags.IS_TAIGA)) return MapTile.Kind.TAIGA;
        if (biome.is(BiomeTags.IS_MOUNTAIN)) return MapTile.Kind.STONE;
        if (biome.is(BiomeTags.IS_HILL)) return MapTile.Kind.HILLS;
        if (biome.is(Biomes.DARK_FOREST)) return MapTile.Kind.DARK_FOREST;
        if (biome.is(BiomeTags.IS_FOREST)) return MapTile.Kind.FOREST;
        return MapTile.Kind.PLAINS;
    }
}
