package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.loading.FMLPaths;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class MarketPriceManager 
{
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private static final Path CONFIG_PATH = FMLPaths.CONFIGDIR.get()
            .resolve(EmeraldTycoonMain.MODID)
            .resolve("custom_prices.json");

    public record PriceRule(
            @Nullable MarketCategory categoryOverride,
            long baseFragments,
            long minFragments,
            long maxFragments
    ) {
        public long clamp(long calculatedFragments) 
        {
            long min = Math.max(1L, minFragments);
            long max = maxFragments > 0L ? Math.max(min, maxFragments) : Long.MAX_VALUE;
            return Math.min(max, Math.max(min, calculatedFragments));
        }
    }

    private static volatile Map<MarketCategory, Long> categoryDefaults = defaultCategoryMap();
    private static volatile Map<ResourceLocation, PriceRule> itemRules = Map.of();
    private static volatile Map<TagKey<Item>, PriceRule> tagRules = Map.of();

    private MarketPriceManager() {}

    private static final String DEFAULT_RESOURCE_PATH =
            "/assets/" + EmeraldTycoonMain.MODID + "/default_prices.json";

    public static synchronized void loadOrCreate() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            if (Files.notExists(CONFIG_PATH)) {
                copyDefaultFromResources(CONFIG_PATH);
            }

            try (Reader reader = Files.newBufferedReader(CONFIG_PATH, StandardCharsets.UTF_8)) {
                JsonObject root = GSON.fromJson(reader, JsonObject.class);
                if (root == null) {
                    EmeraldTycoonMain.LOGGER.warn("Empty JSON in {}, keeping defaults.", CONFIG_PATH);
                    return;
                }
                parseRoot(root);
                EmeraldTycoonMain.LOGGER.info(
                        "Loaded {} item price rules and {} tag price rules from {}",
                        itemRules.size(), tagRules.size(), CONFIG_PATH
                );
            }
        } catch (IOException | JsonParseException e) {
            EmeraldTycoonMain.LOGGER.error("Failed to load custom market prices from {}", CONFIG_PATH, e);
        }
    }

    private static void copyDefaultFromResources(Path targetPath) throws IOException {
        try (InputStream in = MarketPriceManager.class.getResourceAsStream(DEFAULT_RESOURCE_PATH)) {
            if (in != null) {
                Files.copy(in, targetPath, StandardCopyOption.REPLACE_EXISTING);
                return;
            }
        }

        EmeraldTycoonMain.LOGGER.warn(
                "Resource {} not found on classpath; writing minimal fallback JSON to {}",
                DEFAULT_RESOURCE_PATH, targetPath
        );
        JsonObject fallback = new JsonObject();
        fallback.add("categoryDefaultsFragments", new JsonObject());
        fallback.add("items", new JsonObject());
        fallback.add("tags", new JsonObject());
        try (Writer writer = Files.newBufferedWriter(targetPath, StandardCharsets.UTF_8)) {
            GSON.toJson(fallback, writer);
        }
    }

    public static PriceRule resolveRule(ItemStack stack) {
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        PriceRule directRule = itemRules.get(itemId);
        if (directRule != null) {
            return directRule;
        }

        if (!tagRules.isEmpty()) {
            for (TagKey<Item> itemTag : stack.getTags().toList()) {
                PriceRule tagRule = tagRules.get(itemTag);
                if (tagRule != null) {
                    return tagRule;
                }
            }
        }

        MarketCategory fallbackCategory = MarketCategory.classify(stack);
        long base = categoryDefaults.getOrDefault(fallbackCategory, fallbackCategory.defaultBaseFragments());
        return new PriceRule(fallbackCategory, base, 1L, 0L);
    }

    public static MarketCategory resolveCategory(ItemStack stack) {
        PriceRule rule = resolveRule(stack);
        if (rule.categoryOverride() != null) {
            return rule.categoryOverride();
        }
        return MarketCategory.classify(stack);
    }

    private static void parseRoot(JsonObject root) {
        Map<MarketCategory, Long> parsedCategories = defaultCategoryMap();
        if (root.has("categoryDefaultsFragments") && root.get("categoryDefaultsFragments").isJsonObject()) {
            JsonObject catObj = root.getAsJsonObject("categoryDefaultsFragments");
            for (Map.Entry<String, JsonElement> entry : catObj.entrySet()) {
                MarketCategory cat = parseCategory(entry.getKey());
                if (cat != null && entry.getValue().isJsonPrimitive()) {
                    long val = Math.max(1L, entry.getValue().getAsLong());
                    parsedCategories.put(cat, val);
                }
            }
        }

        Map<ResourceLocation, PriceRule> parsedItems = new HashMap<>();
        if (root.has("items") && root.get("items").isJsonObject()) {
            JsonObject itemsObj = root.getAsJsonObject("items");
            for (Map.Entry<String, JsonElement> entry : itemsObj.entrySet()) {
                ResourceLocation itemId = ResourceLocation.tryParse(entry.getKey());
                if (itemId == null) {
                    EmeraldTycoonMain.LOGGER.warn("Skipping invalid item ID '{}' in custom_prices.json", entry.getKey());
                    continue;
                }
                if (!BuiltInRegistries.ITEM.containsKey(itemId)) {
                    EmeraldTycoonMain.LOGGER.warn("Item '{}' is not registered (mod missing or typo), skipping.", itemId);
                    continue;
                }
                if (entry.getValue().isJsonObject()) {
                    PriceRule rule = parseRuleObject(entry.getValue().getAsJsonObject(), parsedCategories);
                    if (rule != null) {
                        parsedItems.put(itemId, rule);
                    }
                }
            }
        }

        Map<TagKey<Item>, PriceRule> parsedTags = new LinkedHashMap<>();
        if (root.has("tags") && root.get("tags").isJsonObject()) {
            JsonObject tagsObj = root.getAsJsonObject("tags");
            for (Map.Entry<String, JsonElement> entry : tagsObj.entrySet()) {
                String rawKey = entry.getKey().startsWith("#") ? entry.getKey().substring(1) : entry.getKey();
                ResourceLocation tagId = ResourceLocation.tryParse(rawKey);
                if (tagId == null) {
                    EmeraldTycoonMain.LOGGER.warn("Skipping invalid item tag '{}' in custom_prices.json", entry.getKey());
                    continue;
                }
                if (entry.getValue().isJsonObject()) {
                    PriceRule rule = parseRuleObject(entry.getValue().getAsJsonObject(), parsedCategories);
                    if (rule != null) {
                        TagKey<Item> tagKey = TagKey.create(Registries.ITEM, tagId);
                        parsedTags.put(tagKey, rule);
                    }
                }
            }
        }

        categoryDefaults = Map.copyOf(parsedCategories);
        itemRules = Map.copyOf(parsedItems);
        tagRules = Map.copyOf(parsedTags);
    }

    @Nullable
    private static PriceRule parseRuleObject(JsonObject obj, Map<MarketCategory, Long> parsedCategories) {
        MarketCategory category = obj.has("category")
                ? parseCategory(obj.get("category").getAsString())
                : null;

        long baseFragments;
        if (obj.has("baseFragments")) {
            baseFragments = Math.max(1L, obj.get("baseFragments").getAsLong());
        } else if (obj.has("baseEmeralds")) {
            baseFragments = Math.max(1L, Math.round(obj.get("baseEmeralds").getAsDouble() * CurrencyMath.FRAGMENTS_PER_EMERALD));
        } else if (category != null) {
            baseFragments = parsedCategories.getOrDefault(category, category.defaultBaseFragments());
        } else {
            return null;
        }

        long minFragments = obj.has("minFragments")
                ? Math.max(1L, obj.get("minFragments").getAsLong())
                : (obj.has("minEmeralds")
                ? Math.max(1L, Math.round(obj.get("minEmeralds").getAsDouble() * CurrencyMath.FRAGMENTS_PER_EMERALD))
                : 1L);

        long maxFragments = obj.has("maxFragments")
                ? Math.max(0L, obj.get("maxFragments").getAsLong())
                : (obj.has("maxEmeralds")
                ? Math.max(0L, Math.round(obj.get("maxEmeralds").getAsDouble() * CurrencyMath.FRAGMENTS_PER_EMERALD))
                : 0L);

        return new PriceRule(category, baseFragments, minFragments, maxFragments);
    }

    @Nullable
    private static MarketCategory parseCategory(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return MarketCategory.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static Map<MarketCategory, Long> defaultCategoryMap() {
        Map<MarketCategory, Long> map = new EnumMap<>(MarketCategory.class);
        for (MarketCategory cat : MarketCategory.values()) {
            map.put(cat, cat.defaultBaseFragments());
        }
        return map;
    }

    private static void writeDefaultTemplate(Path path) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("_comment", "1 Emerald = 9 fragments. You may specify baseFragments (integer) or baseEmeralds (decimal).");

        JsonObject categories = new JsonObject();
        categories.addProperty("FOOD", 18);
        categories.addProperty("RESOURCES", 27);
        categories.addProperty("GOODS", 45);
        root.add("categoryDefaultsFragments", categories);

        JsonObject items = new JsonObject();

        JsonObject bread = new JsonObject();
        bread.addProperty("category", "FOOD");
        bread.addProperty("baseFragments", 18);
        bread.addProperty("minFragments", 6);
        bread.addProperty("maxFragments", 72);
        items.add("minecraft:bread", bread);

        JsonObject ironIngot = new JsonObject();
        ironIngot.addProperty("category", "RESOURCES");
        ironIngot.addProperty("baseFragments", 36);
        ironIngot.addProperty("minFragments", 12);
        ironIngot.addProperty("maxFragments", 144);
        items.add("minecraft:iron_ingot", ironIngot);

        JsonObject diamond = new JsonObject();
        diamond.addProperty("category", "GOODS");
        diamond.addProperty("baseFragments", 270);
        diamond.addProperty("minFragments", 90);
        diamond.addProperty("maxFragments", 900);
        items.add("minecraft:diamond", diamond);

        root.add("items", items);

        JsonObject tags = new JsonObject();
        JsonObject logs = new JsonObject();
        logs.addProperty("category", "RESOURCES");
        logs.addProperty("baseFragments", 12);
        tags.add("minecraft:logs", logs);
        root.add("tags", tags);

        try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            GSON.toJson(root, writer);
        }
    }
}