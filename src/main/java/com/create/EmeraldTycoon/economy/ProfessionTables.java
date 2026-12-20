package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;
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
import java.util.concurrent.ConcurrentHashMap;

/** What each profession consumes and produces, from config/emeraldtycoon/professions/*.json. */
public final class ProfessionTables {
    private ProfessionTables() {}

    public record Entry(Item item, int tier, double amount) {}
    public record Table(List<Entry> consumes, List<Entry> produces) {}

    private static final Table EMPTY = new Table(List.of(), List.of());
    private static final String[] DEFAULTS = {
            "common", "none", "nitwit", "armorer", "butcher", "cartographer", "cleric", "farmer", "fisherman",
            "fletcher", "leatherworker", "librarian", "mason", "shepherd", "toolsmith", "weaponsmith"
    };

    private static volatile Map<String, Table> tables = Map.of();
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();   // professions with no file

    public static synchronized void reload() {
        Path dir = FMLPaths.CONFIGDIR.get().resolve(EmeraldTycoonMain.MODID).resolve("professions");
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
                        loaded.put(name, new Table(read(root, "consumes"), read(root, "produces")));
                    } catch (IOException | RuntimeException e) {
                        EmeraldTycoonMain.LOGGER.error("Skipping bad profession file {}", file, e);
                    }
                }
            }
            tables = Map.copyOf(loaded);
            WARNED.clear();
            EmeraldTycoonMain.LOGGER.info("Loaded profession tables: {}", tables.keySet());
        } catch (IOException e) {
            EmeraldTycoonMain.LOGGER.error("Failed to load profession tables from {}", dir, e);
        }
    }

    /** Entries this villager has unlocked. Consumption includes the shared "common" list. */
    public static List<Entry> consumedBy(Villager villager) {
        List<Entry> out = new ArrayList<>(unlocked(tables.getOrDefault("common", EMPTY).consumes(), villager));
        out.addAll(unlocked(tableFor(villager).consumes(), villager));
        return out;
    }

    public static List<Entry> producedBy(Villager villager) {
        return unlocked(tableFor(villager).produces(), villager);
    }

    /** Everything the profession can ever produce, including tiers this villager has not reached yet. */
    public static List<Entry> allProducedBy(Villager villager) {
        return tableFor(villager).produces();
    }

    /** Vanilla: "farmer.json". Modded: "modid.profession.json". */
    private static Table tableFor(Villager villager) {
        ResourceLocation id = BuiltInRegistries.VILLAGER_PROFESSION.getKey(villager.getVillagerData().getProfession());
        String key = id.getNamespace().equals("minecraft") ? id.getPath() : id.getNamespace() + "." + id.getPath();
        Table table = tables.get(key);
        if (table == null) {
            if (WARNED.add(key)) {
                EmeraldTycoonMain.LOGGER.warn(
                        "No economy file for profession {}. Add config/{}/professions/{}.json",
                        id, EmeraldTycoonMain.MODID, key);
            }
            return EMPTY;
        }
        return table;
    }

    private static List<Entry> unlocked(List<Entry> entries, Villager villager) {
        int level = villager.getVillagerData().getLevel();
        return entries.stream().filter(e -> e.tier() <= level).toList();
    }

    private static List<Entry> read(JsonObject root, String key) {
        List<Entry> out = new ArrayList<>();
        if (!root.has(key)) {
            return out;
        }
        for (JsonElement element : root.getAsJsonArray(key)) {
            JsonObject o = element.getAsJsonObject();
            ResourceLocation id = ResourceLocation.tryParse(o.get("item").getAsString());
            // Items that don't exist (typo, or mod not installed) are skipped
            if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) {
                EmeraldTycoonMain.LOGGER.warn("Unknown item in profession file: {}", o.get("item"));
                continue;
            }
            out.add(new Entry(BuiltInRegistries.ITEM.get(id),
                    o.has("tier") ? o.get("tier").getAsInt() : 1,
                    o.has("amount") ? Math.max(0.0, o.get("amount").getAsDouble()) : 1.0));
        }
        return List.copyOf(out);
    }

    private static void copyDefault(String name, Path target) throws IOException {
        if (Files.exists(target)) {
            return;
        }
        String resource = "/assets/" + EmeraldTycoonMain.MODID + "/default_professions/" + name + ".json";
        try (InputStream in = ProfessionTables.class.getResourceAsStream(resource)) {
            if (in != null) {
                Files.copy(in, target);
            }
        }
    }
}
