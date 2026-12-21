package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The request whitelist and blacklist, read from config/emeraldtycoon/requests/whitelist.json and blacklist.json.
 *
 * Each file is {"entries": ["minecraft:iron_pickaxe", "#c:foods", "create:*"]} (a bare top-level array works too).
 * The files are created with explanations the first time the server starts. They are read again on server start,
 * on /reload, and whenever the file changes on disk (checked every couple of seconds), so edits apply without a restart.
 *
 * A file that cannot be parsed is logged and ignored: the last good copy stays in force. If the blacklist has never
 * been read successfully, requests are refused altogether until it is fixed, rather than running without it.
 */
public final class RequestLists {
    private RequestLists() {}

    /** The Requests tab shows at most this many entries per list; the server always enforces the whole list. */
    public static final int MAX_ENTRIES = 1024;

    private static final long CHECK_INTERVAL_NANOS = 2_000_000_000L;
    private static final long MISSING = -1L;

    private static final String ENTRY_HELP = """
              "_formats": [
                "Each entry is an item id, an item tag or a whole mod:",
                "  \\"minecraft:iron_pickaxe\\"   one item",
                "  \\"#c:foods\\"                 every item in a tag",
                "  \\"create:*\\"                 every item from a mod",
                "Only items with a crafting-grid recipe can ever be requested, whatever is listed here.",
                "Changes apply within a few seconds of saving the file, or after /reload."
              ],
            """;

    private static final ListFile WHITELIST = new ListFile("whitelist.json",
            "{\n"
                    + "  \"_comment\": \"Items players may request IN ADDITION to the vanilla blocks "
                    + "(or instead of them, if requestVanillaBlocks is false in the server config).\",\n"
                    + ENTRY_HELP
                    + "  \"entries\": []\n"
                    + "}\n");

    private static final ListFile BLACKLIST = new ListFile("blacklist.json",
            "{\n"
                    + "  \"_comment\": \"Items players may NOT request. This always wins over the whitelist and the vanilla blocks. "
                    + "Emerald currency can never be requested, whatever is listed here.\",\n"
                    + ENTRY_HELP
                    + "  \"entries\": []\n"
                    + "}\n");

    private static boolean checked;   // false until the files have been read once
    private static long lastCheck;

    /** Reads both files now. Called on server start and on /reload. */
    public static synchronized void reload() {
        WHITELIST.load();
        BLACKLIST.load();
        checked = true;
        lastCheck = System.nanoTime();
    }

    /** The rules in force right now, picking up edits to the files. Cheap enough to call every few seconds. */
    public static synchronized RequestFilter.Rules current() {
        long now = System.nanoTime();
        if (!checked || now - lastCheck >= CHECK_INTERVAL_NANOS) {
            checked = true;
            lastCheck = now;
            WHITELIST.refresh();
            BLACKLIST.refresh();
        }
        if (!BLACKLIST.usable) {
            // Never read a blacklist successfully: allow nothing rather than run without it
            return new RequestFilter.Rules(List.of(), List.of(), false);
        }
        return new RequestFilter.Rules(BLACKLIST.entries, WHITELIST.entries, EmeraldTycoonConfig.REQUEST_VANILLA_BLOCKS.get());
    }

    private static final class ListFile {
        private final String fileName;
        private final String defaultText;
        private List<String> entries = List.of();
        private boolean usable;               // a good copy is held (or the file legitimately does not exist)
        private long stamp = Long.MIN_VALUE;  // last-modified time of the file as of the last read

        ListFile(String fileName, String defaultText) {
            this.fileName = fileName;
            this.defaultText = defaultText;
        }

        private Path path() {
            return FMLPaths.CONFIGDIR.get().resolve(EmeraldTycoonMain.MODID).resolve("requests").resolve(fileName);
        }

        /** Re-reads the file only if it changed (or appeared, or vanished) since last time. */
        void refresh() {
            if (modified(path()) != stamp) {
                load();
            }
        }

        void load() {
            Path file = path();
            try {
                Files.createDirectories(file.getParent());
                if (!Files.exists(file)) {
                    Files.writeString(file, defaultText, StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                EmeraldTycoonMain.LOGGER.error("Could not create {}", file, e);
            }
            // Recorded before parsing, so a broken file is reported once, not every few seconds
            stamp = modified(file);
            if (stamp == MISSING) {
                usable = true;   // no file and none can be made: nothing is listed
                return;
            }
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                List<String> parsed = parse(JsonParser.parseReader(reader));
                entries = parsed;
                usable = true;
                EmeraldTycoonMain.LOGGER.info("Loaded {} request entries from {}", parsed.size(), file);
                if (parsed.size() > MAX_ENTRIES) {
                    EmeraldTycoonMain.LOGGER.warn(
                            "{} has {} entries. The Requests tab only shows the first {}, but the server uses all of them. "
                                    + "Tags (\"#c:foods\") and \"modid:*\" cover many items in one entry.",
                            fileName, parsed.size(), MAX_ENTRIES);
                }
            } catch (IOException | RuntimeException e) {
                EmeraldTycoonMain.LOGGER.error("Ignoring {} (not valid): {}. {}", file, e.getMessage(),
                        usable ? "The previous contents stay in force." : "Requests stay off until it is fixed.");
            }
        }

        private List<String> parse(JsonElement root) {
            JsonArray array;
            if (root.isJsonArray()) {
                array = root.getAsJsonArray();
            } else if (root.isJsonObject() && root.getAsJsonObject().has("entries")) {
                array = root.getAsJsonObject().getAsJsonArray("entries");
            } else {
                throw new IllegalArgumentException("expected {\"entries\": [...]} or a plain list");
            }
            Set<String> out = new LinkedHashSet<>();
            for (JsonElement element : array) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                    EmeraldTycoonMain.LOGGER.warn("{}: ignoring {} (entries must be text)", fileName, element);
                    continue;
                }
                String entry = element.getAsString().trim();
                if (entry.isEmpty()) {
                    continue;
                }
                if (valid(entry)) {
                    out.add(entry);
                }
            }
            return List.copyOf(out);
        }

        private boolean valid(String entry) {
            if (entry.startsWith("#")) {
                if (ResourceLocation.tryParse(entry.substring(1)) == null) {
                    EmeraldTycoonMain.LOGGER.warn("{}: ignoring \"{}\" (not a valid tag id)", fileName, entry);
                    return false;
                }
                return true;
            }
            if (entry.endsWith(":*")) {
                if (!entry.substring(0, entry.length() - 2).matches("[a-z0-9_.-]+")) {
                    EmeraldTycoonMain.LOGGER.warn("{}: ignoring \"{}\" (not a valid mod id)", fileName, entry);
                    return false;
                }
                return true;
            }
            ResourceLocation id = ResourceLocation.tryParse(entry);
            if (id == null) {
                EmeraldTycoonMain.LOGGER.warn("{}: ignoring \"{}\" (not a valid item id)", fileName, entry);
                return false;
            }
            if (!BuiltInRegistries.ITEM.containsKey(id)) {
                // Kept: harmless, and correct once the mod is installed. Logged because it may be a typo.
                EmeraldTycoonMain.LOGGER.warn("{}: \"{}\" is not an item on this server (typo, or mod not installed)", fileName, entry);
            }
            return true;
        }

        private static long modified(Path file) {
            try {
                return Files.getLastModifiedTime(file).toMillis();
            } catch (IOException e) {
                return MISSING;
            }
        }
    }
}
