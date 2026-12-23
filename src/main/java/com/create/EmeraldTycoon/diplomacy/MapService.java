package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import com.create.EmeraldTycoon.network.DiplomacyMapTilePayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Paints map tiles in the background and sends them to the players looking at them. */
@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class MapService {
    /** About 4 kB each. */
    private static final int MAX_REMEMBERED = 1024;
    /** The screen asks for a few tiles at a time, so more than this isn't the screen. */
    private static final int MAX_WAITING = 8;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Emerald Tycoon map painter");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    /** A tile being painted while its land changes would otherwise stay out of date. */
    private static final long MAX_AGE_NANOS = 300_000_000_000L;

    private record Painted(byte[] pixels, long time) {}

    // Only touched on the server thread
    private static final Map<MapTile.Key, Painted> DONE = new LinkedHashMap<>(16, 0.75F, true);
    private static final Map<MapTile.Key, List<UUID>> WAITING = new HashMap<>();
    /** Goes up when a server stops, so tiles of one world never end up in the next. */
    private static volatile int session = 0;

    private MapService() {}

    public static void request(ServerPlayer player, DiplomacyMenu menu, MapTile.Key key) {
        MapArea area = menu.getMapArea();
        if (area == null || key.level() < MapTile.MIN_LEVEL || key.level() > MapTile.MAX_LEVEL
                || !area.touches(key)) {
            return;
        }
        Painted done = DONE.get(key);
        if (done != null && System.nanoTime() - done.time() < MAX_AGE_NANOS) {
            PacketDistributor.sendToPlayer(player, new DiplomacyMapTilePayload(key, done.pixels()));
            return;
        }
        UUID id = player.getUUID();
        List<UUID> waiting = WAITING.get(key);
        if (waiting != null) {
            if (!waiting.contains(id)) waiting.add(id);
            return;
        }
        if (WAITING.values().stream().filter(players -> players.contains(id)).count() >= MAX_WAITING) return;
        WAITING.put(key, new ArrayList<>(List.of(id)));

        ServerLevel level = player.serverLevel().getServer().overworld();
        MinecraftServer server = level.getServer();
        int started = session;
        Land land = new Land(level);
        WORKER.execute(() -> {
            if (session != started) return;
            byte[] pixels = paint(land, key);
            server.execute(() -> {
                if (session == started) deliver(server, key, pixels);
            });
        });
    }

    /** The land in this chunk has changed, so tiles showing it have to be painted again when next asked for. */
    static void forget(int chunkX, int chunkZ) {
        if (DONE.isEmpty()) return;
        for (int level = MapTile.MIN_LEVEL; level <= MapTile.MAX_LEVEL; level++) {
            int blocks = MapTile.SIZE << level;
            DONE.remove(new MapTile.Key(level, Math.floorDiv(chunkX * 16, blocks), Math.floorDiv(chunkZ * 16, blocks)));
        }
    }

    private static byte[] paint(Land land, MapTile.Key key) {
        try {
            return MapTile.paint(land, key);
        } catch (RuntimeException | LinkageError error) {
            // E.g. an unusual world generator. The map stays blank there, but still works
            EmeraldTycoonMain.LOGGER.error("Could not paint map tile {}", key, error);
            return new byte[MapTile.SIZE * MapTile.SIZE];
        }
    }

    private static void deliver(MinecraftServer server, MapTile.Key key, byte[] pixels) {
        DONE.put(key, new Painted(pixels, System.nanoTime()));
        if (DONE.size() > MAX_REMEMBERED) {
            DONE.remove(DONE.keySet().iterator().next());
        }
        List<UUID> players = WAITING.remove(key);
        if (players == null) return;
        for (UUID id : players) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null && player.containerMenu instanceof DiplomacyMenu) {
                PacketDistributor.sendToPlayer(player, new DiplomacyMapTilePayload(key, pixels));
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        session++;
        DONE.clear();
        WAITING.clear();
    }
}
