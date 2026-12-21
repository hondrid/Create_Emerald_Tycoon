package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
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
import java.util.UUID;

/** Trips in progress and the outcome of recent ones. Stored with the overworld. */
public final class TripSavedData extends SavedData {
    private static final String DATA_NAME = EmeraldTycoonMain.MODID + "_trips";
    private static final int REPORTS_PER_VILLAGE = 4;

    public record Report(UUID village, int day, String text) {}

    private final Map<UUID, Trip> trips = new LinkedHashMap<>();
    private final List<Report> reports = new ArrayList<>();

    public static TripSavedData get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new Factory<>(TripSavedData::new, TripSavedData::load), DATA_NAME);
    }

    List<Trip> trips() {
        return new ArrayList<>(trips.values());
    }

    boolean isEmpty() {
        return trips.isEmpty();
    }

    @Nullable
    Trip trip(UUID id) {
        return trips.get(id);
    }

    void add(Trip trip) {
        trips.put(trip.id, trip);
        setDirty();
    }

    void remove(UUID id) {
        if (trips.remove(id) != null) setDirty();
    }

    /** True while people from this village are away. */
    public boolean hasTripFrom(UUID villageId) {
        for (Trip trip : trips.values()) {
            if (trip.originVillage.equals(villageId)) return true;
        }
        return false;
    }

    void report(UUID village, int day, String text) {
        reports.add(new Report(village, day, text));
        int seen = 0;
        for (int i = reports.size() - 1; i >= 0; i--) {
            if (reports.get(i).village().equals(village) && ++seen > REPORTS_PER_VILLAGE) {
                reports.remove(i);
            }
        }
        setDirty();
    }

    /** Newest first. */
    List<Report> reportsFor(UUID village) {
        List<Report> out = new ArrayList<>();
        for (int i = reports.size() - 1; i >= 0; i--) {
            if (reports.get(i).village().equals(village)) out.add(reports.get(i));
        }
        return out;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag tripList = new ListTag();
        for (Trip trip : trips.values()) {
            tripList.add(trip.save(registries));
        }
        tag.put("Trips", tripList);

        ListTag reportList = new ListTag();
        for (Report report : reports) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Village", report.village());
            entry.putInt("Day", report.day());
            entry.putString("Text", report.text());
            reportList.add(entry);
        }
        tag.put("Reports", reportList);
        return tag;
    }

    private static TripSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        TripSavedData data = new TripSavedData();
        ListTag tripList = tag.getList("Trips", Tag.TAG_COMPOUND);
        for (int i = 0; i < tripList.size(); i++) {
            Trip trip = Trip.load(tripList.getCompound(i), registries);
            data.trips.put(trip.id, trip);
        }
        ListTag reportList = tag.getList("Reports", Tag.TAG_COMPOUND);
        for (int i = 0; i < reportList.size(); i++) {
            CompoundTag entry = reportList.getCompound(i);
            data.reports.add(new Report(entry.getUUID("Village"), entry.getInt("Day"), entry.getString("Text")));
        }
        return data;
    }
}
