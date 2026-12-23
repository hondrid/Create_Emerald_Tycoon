package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import javax.annotation.Nullable;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Remembers what the surface of the Overworld really looks like wherever chunks have been loaded, so the map and
 * the routes know about roads, bridges and other changes to the land. Kept in the world folder, a file for every
 * 32 by 32 chunks. Written on the server thread, and read by the map and route threads through {@link #reader()}.
 */
@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class Survey {
    private static final int REGION_CHUNKS = 32;
    private static final int REGION_CELLS = REGION_CHUNKS * SurveyCell.PER_CHUNK;
    /** About 130 kB each. */
    private static final int MAX_LOADED = 128;
    private static final int FORMAT = 0x45545301;
    private static final int RESCAN_INTERVAL = 40;

    private static final byte HAS_ROAD = 1;
    private static final byte HAS_BRIDGE = 2;

    @Nullable
    private static volatile Survey current;

    private final MinecraftServer server;
    private final Path folder;
    /** Guarded by this. */
    private final Map<Long, Region> regions = new LinkedHashMap<>(16, 0.75F, true);
    /** Regions known to have no file. Guarded by this. */
    private final Set<Long> missing = new HashSet<>();
    /** Loaded chunks where blocks have changed. Server thread only. */
    private final Set<Long> changed = new HashSet<>();
    private int roadVersion = 0;

    private static final class Region {
        final short[] cells = new short[REGION_CELLS * REGION_CELLS];
        final byte[] flags = new byte[REGION_CHUNKS * REGION_CHUNKS];
        boolean unsaved = false;

        void updateFlags(int chunkX, int chunkZ) {
            byte flag = 0;
            for (int z = 0; z < SurveyCell.PER_CHUNK; z++) {
                for (int x = 0; x < SurveyCell.PER_CHUNK; x++) {
                    short cell = cells[(chunkZ * SurveyCell.PER_CHUNK + z) * REGION_CELLS
                            + chunkX * SurveyCell.PER_CHUNK + x];
                    if (SurveyCell.isRoad(cell)) flag |= HAS_ROAD;
                    if (SurveyCell.isBridge(cell)) flag |= HAS_BRIDGE;
                }
            }
            flags[chunkZ * REGION_CHUNKS + chunkX] = flag;
        }
    }

    private Survey(MinecraftServer server) {
        this.server = server;
        this.folder = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("emeraldtycoon_survey");
    }

    static synchronized Survey of(MinecraftServer server) {
        Survey survey = current;
        if (survey == null || survey.server != server) {
            survey = new Survey(server);
            current = survey;
        }
        return survey;
    }

    /** Goes up whenever a road or bridge appears, changes or disappears. Server thread only. */
    int roadVersion() {
        return roadVersion;
    }

    // ------------------------------------------------------------------ reading

    private static long key(int regionX, int regionZ) {
        return ChunkPos.asLong(regionX, regionZ);
    }

    @Nullable
    private synchronized Region region(int regionX, int regionZ, boolean create) {
        long key = key(regionX, regionZ);
        Region region = regions.get(key);
        if (region != null) return region;
        if (!missing.contains(key)) {
            region = read(file(key));
            if (region == null) missing.add(key);
        }
        if (region == null) {
            if (!create) return null;
            region = new Region();
            missing.remove(key);
        }
        regions.put(key, region);
        if (regions.size() > MAX_LOADED) {
            Iterator<Map.Entry<Long, Region>> oldest = regions.entrySet().iterator();
            Map.Entry<Long, Region> entry = oldest.next();
            if (!entry.getValue().unsaved || write(entry.getKey(), entry.getValue())) {
                oldest.remove();
            }
        }
        return region;
    }

    /** For one thread at a time. Meant for a single job: it keeps hold of every region it has read. */
    Reader reader() {
        return new Reader();
    }

    final class Reader implements SurveyCell.Reader {
        private static final Region NOTHING = new Region();

        private final Map<Long, Region> known = new HashMap<>();
        private long lastKey;
        @Nullable
        private Region last;

        private Region at(int regionX, int regionZ) {
            long key = key(regionX, regionZ);
            if (last == null || key != lastKey) {
                last = known.computeIfAbsent(key, k -> {
                    Region region = region(regionX, regionZ, false);
                    return region != null ? region : NOTHING;
                });
                lastKey = key;
            }
            return last;
        }

        @Override
        public short cell(int cellX, int cellZ) {
            return at(Math.floorDiv(cellX, REGION_CELLS), Math.floorDiv(cellZ, REGION_CELLS))
                    .cells[Math.floorMod(cellZ, REGION_CELLS) * REGION_CELLS + Math.floorMod(cellX, REGION_CELLS)];
        }

        private byte flags(int chunkX, int chunkZ) {
            return at(Math.floorDiv(chunkX, REGION_CHUNKS), Math.floorDiv(chunkZ, REGION_CHUNKS))
                    .flags[Math.floorMod(chunkZ, REGION_CHUNKS) * REGION_CHUNKS + Math.floorMod(chunkX, REGION_CHUNKS)];
        }

        @Override
        public boolean hasRoads(int chunkX, int chunkZ) {
            return (flags(chunkX, chunkZ) & HAS_ROAD) != 0;
        }

        @Override
        public boolean hasBridge(int chunkX, int chunkZ) {
            return (flags(chunkX, chunkZ) & HAS_BRIDGE) != 0;
        }
    }

    // ------------------------------------------------------------------ recording

    private void record(LevelChunk chunk) {
        short[] seen = SurveyScanner.scan(chunk);
        int chunkX = chunk.getPos().x, chunkZ = chunk.getPos().z;
        int inRegionX = Math.floorMod(chunkX, REGION_CHUNKS), inRegionZ = Math.floorMod(chunkZ, REGION_CHUNKS);
        boolean different = false;
        boolean roads = false;
        synchronized (this) {
            Region region = region(Math.floorDiv(chunkX, REGION_CHUNKS), Math.floorDiv(chunkZ, REGION_CHUNKS), true);
            for (int i = 0; i < seen.length; i++) {
                int at = (inRegionZ * SurveyCell.PER_CHUNK + i / SurveyCell.PER_CHUNK) * REGION_CELLS
                        + inRegionX * SurveyCell.PER_CHUNK + i % SurveyCell.PER_CHUNK;
                short before = region.cells[at];
                if (before == seen[i]) continue;
                different = true;
                roads |= SurveyCell.isRoad(before) || SurveyCell.isRoad(seen[i]);
                region.cells[at] = seen[i];
            }
            if (different) {
                region.updateFlags(inRegionX, inRegionZ);
                region.unsaved = true;
            }
        }
        if (roads) roadVersion++;
        if (different) MapService.forget(chunkX, chunkZ);
    }

    private void rescanChanged() {
        if (changed.isEmpty()) return;
        ServerLevel level = server.overworld();
        for (long key : List.copyOf(changed)) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
            if (chunk != null) record(chunk);
        }
        changed.clear();
    }

    @Nullable
    private static Survey forOverworld(LevelAccessor accessor) {
        return accessor instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                ? of(level.getServer()) : null;
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        Survey survey = forOverworld(event.getLevel());
        if (survey != null && event.getChunk() instanceof LevelChunk chunk) survey.record(chunk);
    }

    /** Catches everything that doesn't fire a block event, such as contraptions, explosions and commands. */
    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        Survey survey = forOverworld(event.getLevel());
        if (survey != null && event.getChunk() instanceof LevelChunk chunk) survey.record(chunk);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPlace(BlockEvent.EntityPlaceEvent event) {
        noteChange(event.getLevel(), event.getPos());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onBreak(BlockEvent.BreakEvent event) {
        noteChange(event.getLevel(), event.getPos());
    }

    private static void noteChange(LevelAccessor level, BlockPos pos) {
        Survey survey = forOverworld(level);
        if (survey != null) survey.changed.add(ChunkPos.asLong(pos));
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (event.getServer().getTickCount() % RESCAN_INTERVAL == 0) {
            of(event.getServer()).rescanChanged();
        }
    }

    // ------------------------------------------------------------------ files

    @SubscribeEvent
    public static void onSave(LevelEvent.Save event) {
        Survey survey = forOverworld(event.getLevel());
        if (survey == null) return;
        survey.rescanChanged();
        survey.save();
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        Survey survey = current;
        if (survey == null) return;
        survey.save(); // chunks unloading during the shutdown may have added something
        current = null;
    }

    private synchronized void save() {
        regions.forEach((key, region) -> {
            if (region.unsaved) write(key, region);
        });
    }

    private Path file(long key) {
        return folder.resolve("r." + ChunkPos.getX(key) + "." + ChunkPos.getZ(key) + ".dat");
    }

    private boolean write(long key, Region region) {
        Path file = file(key);
        Path unfinished = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(folder);
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                    new GZIPOutputStream(Files.newOutputStream(unfinished)), 1 << 16))) {
                out.writeInt(FORMAT);
                for (short cell : region.cells) out.writeShort(cell);
            }
            Files.move(unfinished, file, StandardCopyOption.REPLACE_EXISTING);
            region.unsaved = false;
            return true;
        } catch (IOException e) {
            EmeraldTycoonMain.LOGGER.error("Could not save the land survey to {}", file, e);
            return false;
        }
    }

    @Nullable
    private static Region read(Path file) {
        if (!Files.exists(file)) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(Files.newInputStream(file)), 1 << 16))) {
            if (in.readInt() != FORMAT) return null;
            Region region = new Region();
            for (int i = 0; i < region.cells.length; i++) region.cells[i] = in.readShort();
            for (int x = 0; x < REGION_CHUNKS; x++) {
                for (int z = 0; z < REGION_CHUNKS; z++) region.updateFlags(x, z);
            }
            return region;
        } catch (IOException e) {
            // Nothing is lost for good: it fills up again as chunks load
            EmeraldTycoonMain.LOGGER.warn("Could not read the land survey in {}; starting it afresh", file, e);
            return null;
        }
    }
}
