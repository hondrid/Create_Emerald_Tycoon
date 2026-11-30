package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

public final class BiomePriceManager {
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private static final Path CONFIG_PATH = FMLPaths.CONFIGDIR.get()
            .resolve(EmeraldTycoonMain.MODID)
            .resolve("biome_multipliers.json");

    private static final MarketCategory.BiomeMultipliers FALLBACK_DEFAULT =
            new MarketCategory.BiomeMultipliers(1.00f, 1.00f, 1.00f);

    private static volatile MarketCategory.BiomeMultipliers defaultMultipliers = FALLBACK_DEFAULT;
    private static volatile Map<ResourceLocation, MarketCategory.BiomeMultipliers> biomeIdMultipliers = Map.of();
    private static volatile Map<TagKey<Biome>, MarketCategory.BiomeMultipliers> biomeTagMultipliers = Map.of();

    private BiomePriceManager() {}

    public static synchronized void loadOrCreate() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            if (Files.notExists(CONFIG_PATH)) {
                writeDefaultTemplate(CONFIG_PATH);
            }

            try (Reader reader = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
                JsonObject root = GSON.fromJson(reader, JsonObject.class);
                if (root == null) {
                    EmeraldTycoonMain.LOGGER.warn("Empty JSON in {}, keeping current biome multipliers.", CONFIG_PATH);
                    return;
                }
                parseRoot(root);
                EmeraldTycoonMain.LOGGER.info(
                        "Loaded {} biome ID multipliers and {} biome tag multipliers from {}",
                        biomeIdMultipliers.size(), biomeTagMultipliers.size(), CONFIG_PATH
                );
            }
        } catch (IOException | JsonParseException e) {
            EmeraldTycoonMain.LOGGER.error("Failed to load biome multipliers from {}", CONFIG_PATH, e);
        }
    }

    public static MarketCategory.BiomeMultipliers resolve(Holder<Biome> biome) {
        if (biome != null) {
            var keyOpt = biome.unwrapKey();
            if (keyOpt.isPresent()) {
                MarketCategory.BiomeMultipliers direct = biomeIdMultipliers.get(keyOpt.get().location());
                if (direct != null) {
                    return direct;
                }
            }

            if (!biomeTagMultipliers.isEmpty()) {
                for (Map.Entry<TagKey<Biome>, MarketCategory.BiomeMultipliers> entry : biomeTagMultipliers.entrySet()) {
                    if (biome.is(entry.getKey())) {
                        return entry.getValue();
                    }
                }
            }
        }
        return defaultMultipliers;
    }

    private static void parseRoot(JsonObject root) {
        MarketCategory.BiomeMultipliers parsedDefault = FALLBACK_DEFAULT;
        if (root.has("default") && root.get("default").isJsonObject()) {
            parsedDefault = parseMultiplierObject(root.getAsJsonObject("default"), FALLBACK_DEFAULT);
        }

        Map<ResourceLocation, MarketCategory.BiomeMultipliers> parsedIds = new HashMap<>();
        if (root.has("biomes") && root.get("biomes").isJsonObject()) {
            JsonObject biomesObj = root.getAsJsonObject("biomes");
            for (Map.Entry<String, JsonElement> entry : biomesObj.entrySet()) {
                if (!entry.getValue().isJsonObject()) continue;
                ResourceLocation biomeId = ResourceLocation.tryParse(entry.getKey());
                if (biomeId == null) {
                    EmeraldTycoonMain.LOGGER.warn("Invalid biome ID '{}' in biome_multipliers.json", entry.getKey());
                    continue;
                }
                parsedIds.put(biomeId, parseMultiplierObject(entry.getValue().getAsJsonObject(), parsedDefault));
            }
        }

        Map<TagKey<Biome>, MarketCategory.BiomeMultipliers> parsedTags = new LinkedHashMap<>();
        if (root.has("tags") && root.get("tags").isJsonObject()) {
            JsonObject tagsObj = root.getAsJsonObject("tags");
            for (Map.Entry<String, JsonElement> entry : tagsObj.entrySet()) {
                if (!entry.getValue().isJsonObject()) continue;
                String rawKey = entry.getKey().startsWith("#") ? entry.getKey().substring(1) : entry.getKey();
                ResourceLocation tagId = ResourceLocation.tryParse(rawKey);
                if (tagId == null) {
                    EmeraldTycoonMain.LOGGER.warn("Invalid biome tag '{}' in biome_multipliers.json", entry.getKey());
                    continue;
                }
                TagKey<Biome> tagKey = TagKey.create(Registries.BIOME, tagId);
                parsedTags.put(tagKey, parseMultiplierObject(entry.getValue().getAsJsonObject(), parsedDefault));
            }
        }

        defaultMultipliers = parsedDefault;
        biomeIdMultipliers = Map.copyOf(parsedIds);
        biomeTagMultipliers = Map.copyOf(parsedTags);
    }

    private static MarketCategory.BiomeMultipliers parseMultiplierObject(
            JsonObject obj,
            MarketCategory.BiomeMultipliers base
    ) {
        float food = obj.has("foodScarcity")
                ? clampMultiplier(obj.get("foodScarcity").getAsFloat())
                : base.foodScarcity();
        float resources = obj.has("resourceScarcity")
                ? clampMultiplier(obj.get("resourceScarcity").getAsFloat())
                : base.resourceScarcity();
        float goods = obj.has("goodsScarcity")
                ? clampMultiplier(obj.get("goodsScarcity").getAsFloat())
                : base.goodsScarcity();
        return new MarketCategory.BiomeMultipliers(food, resources, goods);
    }

    private static float clampMultiplier(float value) {
        if (!Float.isFinite(value)) return 1.0f;
        return Math.max(0.1f, Math.min(10.0f, value));
    }

    private static void writeDefaultTemplate(Path path) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("_comment", "Higher values increase scarcity/price for that category in matching biomes.");

        JsonObject def = new JsonObject();
        def.addProperty("foodScarcity", 1.00);
        def.addProperty("resourceScarcity", 1.00);
        def.addProperty("goodsScarcity", 1.00);
        root.add("default", def);

        JsonObject biomes = new JsonObject();
        JsonObject plains = new JsonObject();
        plains.addProperty("foodScarcity", 0.75);
        plains.addProperty("resourceScarcity", 1.05);
        plains.addProperty("goodsScarcity", 1.00);
        biomes.add("minecraft:plains", plains);

        JsonObject desert = new JsonObject();
        desert.addProperty("foodScarcity", 1.45);
        desert.addProperty("resourceScarcity", 1.40);
        desert.addProperty("goodsScarcity", 1.00);
        biomes.add("minecraft:desert", desert);
        root.add("biomes", biomes);

        JsonObject tags = new JsonObject();
        JsonObject badlands = new JsonObject();
        badlands.addProperty("foodScarcity", 1.45);
        badlands.addProperty("resourceScarcity", 1.40);
        badlands.addProperty("goodsScarcity", 1.00);
        tags.add("minecraft:is_badlands", badlands);

        JsonObject mountain = new JsonObject();
        mountain.addProperty("foodScarcity", 1.05);
        mountain.addProperty("resourceScarcity", 0.70);
        mountain.addProperty("goodsScarcity", 1.35);
        tags.add("minecraft:is_mountain", mountain);

        JsonObject forest = new JsonObject();
        forest.addProperty("foodScarcity", 0.95);
        forest.addProperty("resourceScarcity", 0.80);
        forest.addProperty("goodsScarcity", 1.05);
        tags.add("minecraft:is_forest", forest);
        root.add("tags", tags);

        try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            GSON.toJson(root, writer);
        }
    }
}