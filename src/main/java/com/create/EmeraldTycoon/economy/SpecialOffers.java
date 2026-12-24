package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What each profession can make as a special order, and what its villagers may wish for, from
 * config/emeraldtycoon/specials/{profession}.json (modded professions: modid.profession.json):
 *
 * {
 *   "specials": [
 *     { "item": "minecraft:diamond_pickaxe", "enchantments": { "minecraft:efficiency": 4, "minecraft:unbreaking": 3 },
 *       "tier": 4, "days": 2,
 *       "inputs": [ { "item": "minecraft:diamond", "amount": 3 }, { "item": "minecraft:stick", "amount": 2 } ] }
 *   ],
 *   "wishes": [ { "item": "minecraft:diamond", "amount": 2, "tier": 1 } ]
 * }
 *
 * A special is made once the village stock holds all of its inputs. tier is the villager level it unlocks at,
 * days is how long it takes once the inputs are in. A wish is an item a villager of that profession may ask the
 * player for; tier is the level from which they may ask for it.
 */
public final class SpecialOffers {
    private SpecialOffers() {}

    public static final int MAX_INPUTS = 6;

    public record Input(Item item, int amount) {}

    /** enchantments is empty for a special that is just a valuable item (an enchanted golden apple, say). */
    public record Offer(
            String key,
            Item item,
            Map<ResourceLocation, Integer> enchantments,
            int tier,
            int days,
            List<Input> inputs
    ) {
        /**
         * The finished item. Empty when an enchantment in the file is not known to the server (a typo, or a mod
         * that is not installed), so such an offer is skipped instead of being sold as a plain item.
         */
        public ItemStack result(HolderLookup.Provider registries) {
            ItemStack stack = new ItemStack(item);
            if (enchantments.isEmpty()) {
                return stack;
            }
            HolderLookup.RegistryLookup<Enchantment> lookup = registries.lookupOrThrow(Registries.ENCHANTMENT);
            Map<Holder<Enchantment>, Integer> found = new HashMap<>();
            for (Map.Entry<ResourceLocation, Integer> entry : enchantments.entrySet()) {
                var holder = lookup.get(ResourceKey.create(Registries.ENCHANTMENT, entry.getKey()));
                if (holder.isEmpty()) {
                    if (WARNED.add("enchantment:" + entry.getKey())) {
                        EmeraldTycoonMain.LOGGER.warn("Special order {} skipped: unknown enchantment {}", key, entry.getKey());
                    }
                    return ItemStack.EMPTY;
                }
                found.put(holder.get(), entry.getValue());
            }
            EnchantmentHelper.updateEnchantments(stack, mutable -> found.forEach(mutable::set));
            return stack;
        }
    }

    public record Wish(Item item, int amount, int tier) {}

    public record Table(List<Offer> offers, List<Wish> wishes) {}

    private static final Table EMPTY = new Table(List.of(), List.of());
    private static final String[] DEFAULTS = {
            "armorer", "butcher", "cartographer", "cleric", "farmer", "fisherman", "fletcher",
            "leatherworker", "librarian", "mason", "shepherd", "toolsmith", "weaponsmith"
    };

    private static volatile Map<String, Table> tables = Map.of();
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();

    public static synchronized void reload() {
        Path dir = FMLPaths.CONFIGDIR.get().resolve(EmeraldTycoonMain.MODID).resolve("specials");
        Map<String, Table> loaded = new HashMap<>();
        try {
            Files.createDirectories(dir);
            for (String name : DEFAULTS) {
                copyDefault(name, dir.resolve(name + ".json"));
            }
            try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.json")) {
                for (Path file : files) {
                    String name = file.getFileName().toString().replace(".json", "");
                    try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                        JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                        loaded.put(name, new Table(readOffers(root, name), readWishes(root, name)));
                    } catch (IOException | RuntimeException e) {
                        EmeraldTycoonMain.LOGGER.error("Skipping bad specials file {}", file, e);
                    }
                }
            }
            tables = Map.copyOf(loaded);
            WARNED.clear();
            EmeraldTycoonMain.LOGGER.info("Loaded special orders and wishes for: {}", tables.keySet());
        } catch (IOException e) {
            EmeraldTycoonMain.LOGGER.error("Failed to load specials from {}", dir, e);
        }
    }

    /** Everything the villager's profession can make, including tiers they have not reached yet. */
    public static List<Offer> offersFor(Villager villager) {
        return offersFor(BuiltInRegistries.VILLAGER_PROFESSION.getKey(villager.getVillagerData().getProfession()));
    }

    public static List<Offer> offersFor(ResourceLocation professionId) {
        return table(professionId).offers();
    }

    /** What this villager might ask for at their current level. */
    public static List<Wish> wishesFor(Villager villager) {
        ResourceLocation id = BuiltInRegistries.VILLAGER_PROFESSION.getKey(villager.getVillagerData().getProfession());
        int level = villager.getVillagerData().getLevel();
        return table(id).wishes().stream().filter(w -> w.tier() <= level).toList();
    }

    private static Table table(ResourceLocation professionId) {
        String key = professionId.getNamespace().equals("minecraft")
                ? professionId.getPath() : professionId.getNamespace() + "." + professionId.getPath();
        return tables.getOrDefault(key, EMPTY);
    }

    // ------------------------------------------------------------------ reading

    private static List<Offer> readOffers(JsonObject root, String file) {
        List<Offer> out = new ArrayList<>();
        if (!root.has("specials")) {
            return out;
        }
        for (JsonElement element : root.getAsJsonArray("specials")) {
            JsonObject o = element.getAsJsonObject();
            Item item = itemOf(o, file);
            if (item == null) {
                continue;
            }
            Map<ResourceLocation, Integer> enchantments = new TreeMap<>();
            if (o.has("enchantments")) {
                for (Map.Entry<String, JsonElement> entry : o.getAsJsonObject("enchantments").entrySet()) {
                    ResourceLocation id = ResourceLocation.tryParse(entry.getKey());
                    int level = entry.getValue().getAsInt();
                    if (id != null && level > 0) {
                        enchantments.put(id, level);
                    }
                }
            }
            List<Input> inputs = new ArrayList<>();
            if (o.has("inputs")) {
                for (JsonElement in : o.getAsJsonArray("inputs")) {
                    JsonObject io = in.getAsJsonObject();
                    Item inputItem = itemOf(io, file);
                    int amount = io.has("amount") ? io.get("amount").getAsInt() : 1;
                    if (inputItem != null && amount > 0 && inputs.size() < MAX_INPUTS) {
                        inputs.add(new Input(inputItem, amount));
                    }
                }
            }
            String key = BuiltInRegistries.ITEM.getKey(item) + "|" + enchantments.entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue()).reduce((a, b) -> a + "," + b).orElse("");
            out.add(new Offer(key, item, Map.copyOf(enchantments),
                    Math.max(1, o.has("tier") ? o.get("tier").getAsInt() : 1),
                    Math.max(1, o.has("days") ? o.get("days").getAsInt() : 1),
                    List.copyOf(inputs)));
        }
        return List.copyOf(out);
    }

    private static List<Wish> readWishes(JsonObject root, String file) {
        List<Wish> out = new ArrayList<>();
        if (!root.has("wishes")) {
            return out;
        }
        for (JsonElement element : root.getAsJsonArray("wishes")) {
            JsonObject o = element.getAsJsonObject();
            Item item = itemOf(o, file);
            if (item != null) {
                out.add(new Wish(item,
                        Math.max(1, o.has("amount") ? o.get("amount").getAsInt() : 1),
                        Math.max(1, o.has("tier") ? o.get("tier").getAsInt() : 1)));
            }
        }
        return List.copyOf(out);
    }

    /** Items that don't exist (typo, or mod not installed) are skipped with a warning. */
    private static Item itemOf(JsonObject o, String file) {
        ResourceLocation id = o.has("item") ? ResourceLocation.tryParse(o.get("item").getAsString()) : null;
        if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) {
            EmeraldTycoonMain.LOGGER.warn("Unknown item in specials/{}.json: {}", file, o.get("item"));
            return null;
        }
        return BuiltInRegistries.ITEM.get(id);
    }

    private static void copyDefault(String name, Path target) throws IOException {
        if (Files.exists(target)) {
            return;
        }
        String resource = "/assets/" + EmeraldTycoonMain.MODID + "/default_specials/" + name + ".json";
        try (InputStream in = SpecialOffers.class.getResourceAsStream(resource)) {
            if (in != null) {
                Files.copy(in, target);
            }
        }
    }
}
