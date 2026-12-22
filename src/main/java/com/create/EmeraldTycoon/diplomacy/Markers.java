package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.MarkerBlock;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Where the caravan waypoints and inn markers are, so they can be listed and used while their chunks
 * aren't loaded. Also remembers the last route taken between two villages and the station each village uses. Overworld only.
 */
public final class Markers extends SavedData {
    private static final String DATA_NAME = EmeraldTycoonMain.MODID + "_markers";

    private final Map<BlockPos, String> waypoints = new LinkedHashMap<>();
    private final Map<BlockPos, String> inns = new LinkedHashMap<>();
    private final Map<String, List<BlockPos>> lastRoutes = new LinkedHashMap<>();
    private final Map<UUID, BlockPos> stations = new LinkedHashMap<>();
    private int nextNumber = 1;

    public static Markers get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(Markers::new, Markers::load), DATA_NAME);
    }

    private Map<BlockPos, String> mapOf(MarkerBlock.Kind kind) {
        return kind == MarkerBlock.Kind.INN ? inns : waypoints;
    }

    /** Records a marker under a default name. Does nothing if it is already known. */
    public void add(MarkerBlock.Kind kind, BlockPos pos) {
        Map<BlockPos, String> map = mapOf(kind);
        if (map.containsKey(pos)) return;
        map.put(pos.immutable(), (kind == MarkerBlock.Kind.INN ? "Inn " : "Waypoint ") + nextNumber++);
        setDirty();
    }

    public void rename(MarkerBlock.Kind kind, BlockPos pos, String name) {
        add(kind, pos);
        mapOf(kind).put(pos.immutable(), name);
        setDirty();
    }

    public void remove(MarkerBlock.Kind kind, BlockPos pos) {
        if (mapOf(kind).remove(pos) != null) setDirty();
    }

    public String name(MarkerBlock.Kind kind, BlockPos pos) {
        return mapOf(kind).getOrDefault(pos, kind == MarkerBlock.Kind.INN ? "Inn" : "Waypoint");
    }

    /** Waypoints that still exist, as far as can be told without loading chunks. */
    Map<BlockPos, String> waypoints(ServerLevel level) {
        prune(level, MarkerBlock.Kind.WAYPOINT);
        return waypoints;
    }

    /** The inn marker nearest to a market, within its village. */
    @Nullable
    BlockPos innFor(ServerLevel level, BlockPos market) {
        prune(level, MarkerBlock.Kind.INN);
        double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
        double best = radius * radius;
        BlockPos found = null;
        for (BlockPos pos : inns.keySet()) {
            double distance = pos.distSqr(market);
            if (distance <= best) {
                best = distance;
                found = pos;
            }
        }
        return found;
    }

    /** Drops entries whose block has gone without telling us (world edits and the like). */
    private void prune(ServerLevel level, MarkerBlock.Kind kind) {
        ServerLevel overworld = level.getServer().overworld();
        boolean changed = mapOf(kind).keySet().removeIf(pos -> overworld.isLoaded(pos)
                && !(overworld.getBlockState(pos).getBlock() instanceof MarkerBlock block && block.kind() == kind));
        if (changed) setDirty();
    }

    List<BlockPos> lastRoute(UUID from, UUID to) {
        return lastRoutes.getOrDefault(from + ">" + to, List.of());
    }

    void setLastRoute(UUID from, UUID to, List<BlockPos> route) {
        lastRoutes.put(from + ">" + to, List.copyOf(route));
        setDirty();
    }

    /** The station a village's Diplomacy Block last found, or null. It may have been removed since. */
    @Nullable
    BlockPos station(UUID village) {
        return stations.get(village);
    }

    void setStation(UUID village, @Nullable BlockPos station) {
        BlockPos previous = station != null ? stations.put(village, station.immutable()) : stations.remove(village);
        if (!Objects.equals(previous, station)) setDirty();
    }

    // ------------------------------------------------------------------ saving

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.put("Waypoints", saveMarkers(waypoints));
        tag.put("Inns", saveMarkers(inns));
        CompoundTag routes = new CompoundTag();
        lastRoutes.forEach((key, route) -> routes.putLongArray(key,
                route.stream().mapToLong(BlockPos::asLong).toArray()));
        tag.put("LastRoutes", routes);
        CompoundTag stops = new CompoundTag();
        stations.forEach((village, pos) -> stops.putLong(village.toString(), pos.asLong()));
        tag.put("Stations", stops);
        tag.putInt("NextNumber", nextNumber);
        return tag;
    }

    private static Markers load(CompoundTag tag, HolderLookup.Provider registries) {
        Markers data = new Markers();
        loadMarkers(tag.getList("Waypoints", Tag.TAG_COMPOUND), data.waypoints);
        loadMarkers(tag.getList("Inns", Tag.TAG_COMPOUND), data.inns);
        CompoundTag routes = tag.getCompound("LastRoutes");
        for (String key : routes.getAllKeys()) {
            List<BlockPos> route = new ArrayList<>();
            for (long packed : routes.getLongArray(key)) {
                route.add(BlockPos.of(packed));
            }
            data.lastRoutes.put(key, route);
        }
        CompoundTag stops = tag.getCompound("Stations");
        for (String key : stops.getAllKeys()) {
            data.stations.put(UUID.fromString(key), BlockPos.of(stops.getLong(key)));
        }
        data.nextNumber = Math.max(1, tag.getInt("NextNumber"));
        return data;
    }

    private static ListTag saveMarkers(Map<BlockPos, String> markers) {
        ListTag out = new ListTag();
        markers.forEach((pos, name) -> {
            CompoundTag entry = new CompoundTag();
            entry.putLong("Pos", pos.asLong());
            entry.putString("Name", name);
            out.add(entry);
        });
        return out;
    }

    private static void loadMarkers(ListTag in, Map<BlockPos, String> out) {
        for (int i = 0; i < in.size(); i++) {
            CompoundTag entry = in.getCompound(i);
            out.put(BlockPos.of(entry.getLong("Pos")), entry.getString("Name"));
        }
    }
}
