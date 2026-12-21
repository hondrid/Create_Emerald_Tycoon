package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.Tags;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Single source of truth for base item prices (in fragments; 1 emerald = 9).
 *
 * Resolution order for any item, vanilla or modded:
 *   1. exact item rule in custom_prices.json
 *   2. first matching tag rule in custom_prices.json (top to bottom)
 *   3. procedural estimate (food value, material tags, durability, stack size, rarity)
 *
 * "multiplier" on a rule scales its base, "namespaces" scales the procedural estimate for a whole mod,
 * "globalMultiplier" scales everything. min/max clamp the live price after demand, mood, biome, etc.
 */
public final class PriceCatalog {
    private PriceCatalog() {}

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String DEFAULT_DIR = "/assets/" + EmeraldTycoonMain.MODID + "/default_prices/";
    private static final String EMPTY_CONFIG = "{\n  \"items\": {},\n  \"tags\": {},\n  \"namespaces\": {}\n}\n";

    public record PriceEntry(long base, long min, long max, MarketCategory category) {
        /** Clamps a live (post-multiplier) unit value into this entry's min/max band. */
        public double clamp(double value) {
            double lo = Math.max(1L, min);
            double hi = max > 0L ? Math.max(lo, (double) max) : Double.MAX_VALUE;
            return Math.min(hi, Math.max(lo, value));
        }
    }

    private record Rule(long base, double multiplier, long min, long max, @Nullable MarketCategory category) {}

    private static volatile Map<ResourceLocation, Rule> itemRules = Map.of();
    private static volatile Map<TagKey<Item>, Rule> tagRules = Map.of();
    private static volatile Map<String, Double> namespaceMultipliers = Map.of();   // "FOOD:modid"
    private static volatile Map<MarketCategory, Double> categoryMultipliers = Map.of();

    private static final Map<Item, PriceEntry> CACHE = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------ public API

    public static PriceEntry resolve(ItemStack stack) {
        return resolve(stack.getItem());
    }

    public static PriceEntry resolve(Item item) {
        return CACHE.computeIfAbsent(item, PriceCatalog::compute);
    }

    /**
     * The only item classifier; use this everywhere a category is needed. Order:
     * <ol>
     *   <li>a rule in the price files (the category is the file it is in)</li>
     *   <li>the emeraldtycoon:market_food / market_resources / market_goods item tags</li>
     *   <li>anything edible is food, common material tags are resources, the rest is goods</li>
     * </ol>
     */
    public static MarketCategory categoryOf(ItemStack stack) {
        return resolve(stack).category();
    }

    /** Call when tags change (TagsUpdatedEvent) so cached estimates are rebuilt. */
    public static void clearCache() {
        CACHE.clear();
    }

    /** Loads prices/food.json, prices/resources.json and prices/goods.json. */
    public static synchronized void reload() {
        Path dir = FMLPaths.CONFIGDIR.get().resolve(EmeraldTycoonMain.MODID).resolve("prices");
        Map<ResourceLocation, Rule> items = new HashMap<>();
        // LinkedHashMap on purpose: first matching tag wins, so file order matters
        Map<TagKey<Item>, Rule> tags = new LinkedHashMap<>();
        Map<String, Double> namespaces = new HashMap<>();
        Map<MarketCategory, Double> categories = new HashMap<>();
        try {
            Files.createDirectories(dir);
            for (MarketCategory category : MarketCategory.values()) {
                String name = category.name().toLowerCase(Locale.ROOT) + ".json";
                Path path = dir.resolve(name);
                if (Files.notExists(path)) {
                    copyDefault(name, path);
                }
                try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    JsonObject root = GSON.fromJson(reader, JsonObject.class);
                    if (root != null) {
                        parse(root, category, items, tags, namespaces, categories);
                    }
                }
            }
            itemRules = Map.copyOf(items);
            tagRules = Collections.unmodifiableMap(tags);
            namespaceMultipliers = Map.copyOf(namespaces);
            categoryMultipliers = Map.copyOf(categories);
            EmeraldTycoonMain.LOGGER.info("Loaded {} item and {} tag price rules from {}",
                    items.size(), tags.size(), dir);
        } catch (IOException | RuntimeException e) {
            EmeraldTycoonMain.LOGGER.error("Failed to load price rules from {}; keeping previous rules.", dir, e);
        }
        CACHE.clear();
    }

    // ------------------------------------------------------------------ resolution

    private static PriceEntry compute(Item item) {
        ItemStack sample = item.getDefaultInstance();
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);

        Rule rule = itemRules.get(id);
        if (rule == null) {
            for (Map.Entry<TagKey<Item>, Rule> entry : tagRules.entrySet()) {
                if (sample.is(entry.getKey())) {
                    rule = entry.getValue();
                    break;
                }
            }
        }

        MarketCategory category = (rule != null && rule.category() != null) ? rule.category() : inferCategory(sample);

        double base;
        if (rule != null && rule.base() > 0L) {
            base = rule.base();
        } else {
            base = estimate(sample)
                    * namespaceMultipliers.getOrDefault(category.name() + ":" + id.getNamespace(), 1.0);
        }
        if (rule != null) {
            base *= rule.multiplier();
        }
        base *= categoryMultipliers.getOrDefault(category, 1.0);

        long min = rule != null ? rule.min() : 1L;
        long max = rule != null ? rule.max() : 0L;
        return new PriceEntry(Math.max(1L, Math.round(base)), min, max, category);
    }

    /** Catch-all estimate; works for any item without configuration. */
    private static double estimate(ItemStack s) {
        Item item = s.getItem();
        int maxStack = s.getMaxStackSize();

        // Starting point by kind of item (not by market category)
        double base = item instanceof BlockItem ? 6.0 : (maxStack > 1 ? 12.0 : 45.0);

        FoodProperties food = s.get(DataComponents.FOOD);
        if (food != null) {
            base = Math.max(4.0, food.nutrition() * 2.0 + food.saturation());
        }

        // Material anchors from common tags (NeoForge "c:" tags cover most modded materials)
        if (s.is(Tags.Items.STORAGE_BLOCKS)) {
            base = Math.max(base, 144.0);
        } else if (s.is(Tags.Items.GEMS)) {
            base = Math.max(base, 81.0);
        } else if (s.is(Tags.Items.INGOTS)) {
            base = Math.max(base, 36.0);
        } else if (s.is(Tags.Items.ORES)) {
            base = Math.max(base, 27.0);
        } else if (s.is(Tags.Items.RAW_MATERIALS)) {
            base = Math.max(base, 24.0);
        } else if (s.is(Tags.Items.DUSTS)) {
            base = Math.max(base, 12.0);
        } else if (s.is(ItemTags.LOGS)) {
            base = Math.max(base, 12.0);
        } else if (s.is(ItemTags.PLANKS)) {
            base = Math.max(base, 4.0);
        } else if (s.is(Tags.Items.NUGGETS)) {
            base = Math.max(base, 4.0);
        } else if (s.is(Tags.Items.COBBLESTONES)) {
            base = Math.max(base, 3.0);
        }

        // Tools, weapons and armor scale with durability
        Integer maxDamage = s.get(DataComponents.MAX_DAMAGE);
        if (maxDamage != null && maxDamage > 0) {
            base = Math.max(base, 27.0) + Math.sqrt(maxDamage) * 2.5;
        }

        // Items that stack to 16 are scarcer than their 64-stack cousins
        if (maxStack > 1 && maxStack < 64) {
            base *= (64.0 / maxStack) * 0.65;
        }

        return base * rarityMultiplier(s.getOrDefault(DataComponents.RARITY, Rarity.COMMON));
    }

    private static double rarityMultiplier(Rarity rarity) {
        return switch (rarity) {
            case COMMON -> 1.0;
            case UNCOMMON -> 1.35;
            case RARE -> 1.85;
            case EPIC -> 2.75;
        };
    }

    private static MarketCategory inferCategory(ItemStack s) {
        // The mod's own tags beat the guesses below
        for (MarketCategory category : MarketCategory.values()) {
            if (s.is(category.tag())) {
                return category;
            }
        }
        if (s.has(DataComponents.FOOD)) {
            return MarketCategory.FOOD;
        }
        if (s.is(Tags.Items.INGOTS) || s.is(Tags.Items.RAW_MATERIALS) || s.is(Tags.Items.ORES)
                || s.is(Tags.Items.GEMS) || s.is(Tags.Items.NUGGETS) || s.is(Tags.Items.DUSTS)
                || s.is(Tags.Items.STORAGE_BLOCKS) || s.is(Tags.Items.COBBLESTONES)
                || s.is(ItemTags.LOGS) || s.is(ItemTags.PLANKS)) {
            return MarketCategory.RESOURCES;
        }
        return MarketCategory.GOODS;
    }

    // ------------------------------------------------------------------ JSON parsing

    private static void parse(
            JsonObject root,
            MarketCategory category,
            Map<ResourceLocation, Rule> items,
            Map<TagKey<Item>, Rule> tags,
            Map<String, Double> namespaces,
            Map<MarketCategory, Double> categories
    ) {
        if (root.has("categoryMultiplier")) {
            categories.put(category, clampMult(root.get("categoryMultiplier").getAsDouble()));
        }

        forEachObject(root, "items", (key, obj) -> {
            ResourceLocation id = ResourceLocation.tryParse(key);
            if (id == null) {
                EmeraldTycoonMain.LOGGER.warn("Invalid item id '{}' in custom_prices.json", key);
                return;
            }
            // Rules for mods that aren't installed are normal in modpacks, so no warning here
            if (items.putIfAbsent(id, parseRule(obj, category)) != null) {
                EmeraldTycoonMain.LOGGER.warn("'{}' is priced in more than one file; keeping the first", key);
            }
        });

        forEachObject(root, "tags", (key, obj) -> {
            String raw = key.startsWith("#") ? key.substring(1) : key;
            ResourceLocation id = ResourceLocation.tryParse(raw);
            if (id == null) {
                EmeraldTycoonMain.LOGGER.warn("Invalid tag '{}' in custom_prices.json", key);
                return;
            }
            tags.putIfAbsent(TagKey.create(Registries.ITEM, id), parseRule(obj, category));
        });

        if (root.has("namespaces") && root.get("namespaces").isJsonObject()) {
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("namespaces").entrySet()) {
                try {
                    namespaces.put(category.name() + ":" + e.getKey(), clampMult(e.getValue().getAsDouble()));
                } catch (RuntimeException ex) {
                    EmeraldTycoonMain.LOGGER.warn("Bad namespace multiplier '{}'", e.getKey());
                }
            }
        }
    }

    private static Rule parseRule(JsonObject o, MarketCategory category) {
        long base = -1L;
        if (o.has("baseFragments")) {
            base = Math.max(1L, o.get("baseFragments").getAsLong());
        } else if (o.has("baseEmeralds")) {
            base = Math.max(1L, Math.round(o.get("baseEmeralds").getAsDouble() * CurrencyMath.FRAGMENTS_PER_EMERALD));
        }
        double multiplier = o.has("multiplier") ? clampMult(o.get("multiplier").getAsDouble()) : 1.0;
        long min = readFragments(o, "minFragments", "minEmeralds", 1L);
        long max = readFragments(o, "maxFragments", "maxEmeralds", 0L);
        return new Rule(base, multiplier, Math.max(1L, min), Math.max(0L, max), category);
    }

    private static long readFragments(JsonObject o, String fragmentKey, String emeraldKey, long fallback) {
        if (o.has(fragmentKey)) {
            return o.get(fragmentKey).getAsLong();
        }
        if (o.has(emeraldKey)) {
            return Math.round(o.get(emeraldKey).getAsDouble() * CurrencyMath.FRAGMENTS_PER_EMERALD);
        }
        return fallback;
    }

    private static double clampMult(double v) {
        return Double.isFinite(v) ? Math.max(0.01, Math.min(100.0, v)) : 1.0;
    }

    /** Runs the action per object entry; one bad entry is skipped instead of losing the whole file. */
    private static void forEachObject(JsonObject root, String key, BiConsumer<String, JsonObject> action) {
        if (!root.has(key) || !root.get(key).isJsonObject()) {
            return;
        }
        for (Map.Entry<String, JsonElement> e : root.getAsJsonObject(key).entrySet()) {
            if (e.getKey().startsWith("_") || !e.getValue().isJsonObject()) {
                continue;
            }
            try {
                action.accept(e.getKey(), e.getValue().getAsJsonObject());
            } catch (RuntimeException ex) {
                EmeraldTycoonMain.LOGGER.warn("Skipping bad price entry '{}' in '{}': {}", e.getKey(), key, ex.toString());
            }
        }
    }

    private static void copyDefault(String name, Path target) throws IOException {
        try (InputStream in = PriceCatalog.class.getResourceAsStream(DEFAULT_DIR + name)) {
            if (in != null) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                return;
            }
        }
        EmeraldTycoonMain.LOGGER.warn("Default price resource {} missing; writing an empty config.", name);
        Files.writeString(target, EMPTY_CONFIG, StandardCharsets.UTF_8);
    }
}