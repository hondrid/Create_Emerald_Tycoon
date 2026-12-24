package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class VillageEconomySaveData extends SavedData {
    public static final String DATA_NAME = EmeraldTycoonMain.MODID + "_village_economy";

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long READ_RETRY_MILLIS = 10_000L;

    public record PendingBellRebind(UUID villageId, BlockPos originPos, int brokenOnDay) {
        public boolean isExpired(int currentDay, int graceDays) {
            return (currentDay - brokenOnDay) > graceDays;
        }
    }

    private final Map<UUID, VillageEconomy> economies = new HashMap<>();
    /** Villages whose last database read failed, with the time of the next attempt. */
    private final Map<UUID, Long> unreadable = new HashMap<>();
    private final Map<BlockPos, UUID> bellToVillageId = new HashMap<>();
    private final List<PendingBellRebind> pendingRebinds = new ArrayList<>();
    private final Set<BlockPos> marketPositions = new HashSet<>();
    private final Map<BlockPos, MarketInfo> marketInfo = new HashMap<>();

    /**
     * What is remembered about a market while its chunks are unloaded: the village it serves, the transport
     * animals seen at the last census and what that village wanted (used to price a visiting caravan).
     */
    public record MarketInfo(UUID villageId, int transportAnimals, Map<ResourceLocation, Integer> needs) {}

    public VillageEconomySaveData() {}

    public static VillageEconomySaveData get(Level level) {
        if (!(level instanceof ServerLevel serverLevel)) {
            throw new IllegalStateException("VillageEconomySaveData can only be accessed on a ServerLevel");
        }
        ServerLevel overworld = serverLevel.getServer().getLevel(Level.OVERWORLD);
        if (overworld == null) {
            overworld = serverLevel;
        }
        return overworld.getDataStorage().computeIfAbsent(
                new Factory<>(VillageEconomySaveData::new, VillageEconomySaveData::load),
                DATA_NAME
        );
    }

    public void registerMarketPos(BlockPos marketPos) {
        if (marketPositions.add(marketPos.immutable())) {
            setDirty();
        }
    }

    public void unregisterMarketPos(BlockPos marketPos) {
        marketInfo.remove(marketPos);
        if (marketPositions.remove(marketPos.immutable())) {
            setDirty();
        }
    }

    @Nullable
    public MarketInfo getMarketInfo(BlockPos marketPos) {
        return marketInfo.get(marketPos);
    }

    /** Remembers which village a market serves, keeping the last census figures. */
    public void recordMarketVillage(BlockPos marketPos, UUID villageId) {
        MarketInfo old = marketInfo.get(marketPos);
        if (old != null && old.villageId().equals(villageId)) {
            return;
        }
        marketInfo.put(marketPos.immutable(), new MarketInfo(villageId, 0, Map.of()));
        setDirty();
    }

    public void recordMarketCensus(BlockPos marketPos, UUID villageId, int transportAnimals,
                                   Map<ResourceLocation, Integer> needs) {
        MarketInfo next = new MarketInfo(villageId, transportAnimals, Map.copyOf(needs));
        if (!next.equals(marketInfo.put(marketPos.immutable(), next))) {
            setDirty();
        }
    }

    public Set<BlockPos> getMarketPositions() {
        return Collections.unmodifiableSet(marketPositions);
    }

    /** Null when there is no such village, or it can't be read right now (see {@link #isUnreadable}). */
    @Nullable
    public VillageEconomy getEconomy(UUID villageId) {
        if (villageId == null) {
            return null;
        }
        VillageEconomy existing = economies.get(villageId);
        return existing != null ? existing : readEconomy(villageId, 0);
    }

    /** True when a village may well be saved but the last attempt to read it failed. */
    public boolean isUnreadable(UUID villageId) {
        return unreadable.containsKey(villageId);
    }

    @Nullable
    private VillageEconomy readEconomy(UUID villageId, int fallbackDay) {
        Long retryAt = unreadable.get(villageId);
        if (retryAt != null && System.currentTimeMillis() < retryAt) {
            return null;
        }
        try {
            VillageEconomy loaded = VillageEconomy.loadFromDatabase(villageId, fallbackDay);
            unreadable.remove(villageId);
            if (loaded != null) {
                economies.put(villageId, loaded);
            }
            return loaded;
        } catch (SQLException | RuntimeException e) {
            unreadable.put(villageId, System.currentTimeMillis() + READ_RETRY_MILLIS);
            LOGGER.error("Could not read village {}; it is paused and its saved data is left alone", villageId, e);
            return null;
        }
    }

    /** Null only when the village can't be read, so nothing is created on top of saved data. */
    @Nullable
    public VillageEconomy getOrCreateEconomy(UUID villageId, int currentDay) {
        VillageEconomy existing = getEconomy(villageId);
        if (existing != null || isUnreadable(villageId)) {
            return existing;
        }
        VillageEconomy created = new VillageEconomy(villageId, currentDay);
        economies.put(villageId, created);
        EconomyDatabaseManager.syncVillageToDatabase(created);
        setDirty();
        return created;
    }

    private void preload(UUID villageId, int fallbackDay) {
        if (economies.containsKey(villageId)) {
            return;
        }
        if (readEconomy(villageId, fallbackDay) == null && !isUnreadable(villageId)) {
            economies.put(villageId, new VillageEconomy(villageId, fallbackDay));
        }
    }

    public void recordBellBroken(BlockPos brokenBellPos, int currentDay) {
        BlockPos immutablePos = brokenBellPos.immutable();
        pruneExpiredRebinds(currentDay);

        UUID boundId = bellToVillageId.remove(immutablePos);
        if (boundId != null) {
            boolean alreadyPending = pendingRebinds.stream()
                    .anyMatch(p -> p.villageId().equals(boundId));
            if (!alreadyPending) {
                pendingRebinds.add(new PendingBellRebind(boundId, immutablePos, currentDay));
            }
            setDirty();
        }
    }

    @Nullable
    public VillageEconomy getOrCreateForBell(BlockPos bellPos, int currentDay) {
        BlockPos immutablePos = bellPos.immutable();
        int graceDays = EmeraldTycoonConfig.BELL_GRACE_DAYS.get();
        int relocationRadius = EmeraldTycoonConfig.BELL_RELOCATION_RADIUS.get();

        boolean pruned = pruneExpiredRebinds(currentDay);

        UUID existing = bellToVillageId.get(immutablePos);
        if (existing != null) {
            if (pruned) {
                setDirty();
            }
            return getOrCreateEconomy(existing, currentDay);
        }

        double maxDistSq = (double) relocationRadius * (double) relocationRadius;
        PendingBellRebind bestMatch = null;
        double bestDistSq = Double.MAX_VALUE;

        for (PendingBellRebind pending : pendingRebinds) {
            double distSq = pending.originPos().distSqr(immutablePos);
            if (distSq <= maxDistSq && distSq < bestDistSq) {
                bestDistSq = distSq;
                bestMatch = pending;
            }
        }

        UUID targetId;
        if (bestMatch != null) {
            targetId = bestMatch.villageId();
            pendingRebinds.remove(bestMatch);
        } else {
            targetId = UUID.randomUUID();
        }

        bellToVillageId.put(immutablePos, targetId);
        setDirty();
        return getOrCreateEconomy(targetId, currentDay);
    }

    public boolean pruneExpiredRebinds(int currentDay) {
        int graceDays = EmeraldTycoonConfig.BELL_GRACE_DAYS.get();
        boolean removed = false;
        Iterator<PendingBellRebind> iterator = pendingRebinds.iterator();
        while (iterator.hasNext()) {
            PendingBellRebind entry = iterator.next();
            if (entry.isExpired(currentDay, graceDays)) {
                iterator.remove();
                removed = true;
            }
        }
        return removed;
    }

    @Nullable
    public UUID getVillageIdForBell(BlockPos bellPos) {
        return bellToVillageId.get(bellPos.immutable());
    }

    public Map<BlockPos, UUID> getBellMappings() {
        return Collections.unmodifiableMap(bellToVillageId);
    }

    public List<PendingBellRebind> getPendingRebinds() {
        return Collections.unmodifiableList(pendingRebinds);
    }

    public Map<UUID, VillageEconomy> getAllEconomies() {
        return Collections.unmodifiableMap(economies);
    }

    public void flushDirtyEconomies() {
        EconomyDatabaseManager.flush(economies.values());
    }

    public void markEconomyDirty() {
        setDirty();   // no database work here any more
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        // Sync active economies to SQLite and store only lightweight ID/day links in NBT
        ListTag villageLinks = new ListTag();
        for (VillageEconomy economy : economies.values()) {
            EconomyDatabaseManager.syncVillageToDatabase(economy);
            CompoundTag link = new CompoundTag();
            link.putUUID("VillageId", economy.getVillageId());
            link.putInt("LastUpdatedDay", economy.getLastUpdatedDay());
            villageLinks.add(link);
        }
        tag.put("VillageLinks", villageLinks);

        ListTag bellList = new ListTag();
        for (Map.Entry<BlockPos, UUID> entry : bellToVillageId.entrySet()) {
            CompoundTag bellEntry = new CompoundTag();
            bellEntry.put("BellPos", NbtUtils.writeBlockPos(entry.getKey()));
            bellEntry.putUUID("VillageId", entry.getValue());
            bellList.add(bellEntry);
        }
        tag.put("BellBindings", bellList);

        ListTag pendingList = new ListTag();
        for (PendingBellRebind pending : pendingRebinds) {
            CompoundTag pendingEntry = new CompoundTag();
            pendingEntry.putUUID("VillageId", pending.villageId());
            pendingEntry.put("OriginPos", NbtUtils.writeBlockPos(pending.originPos()));
            pendingEntry.putInt("BrokenOnDay", pending.brokenOnDay());
            pendingList.add(pendingEntry);
        }
        tag.put("PendingBellRebinds", pendingList);

        ListTag marketList = new ListTag();
        for (BlockPos marketPos : marketPositions) {
            marketList.add(NbtUtils.writeBlockPos(marketPos));
        }
        tag.put("MarketPositions", marketList);

        ListTag infoList = new ListTag();
        for (Map.Entry<BlockPos, MarketInfo> entry : marketInfo.entrySet()) {
            CompoundTag info = new CompoundTag();
            info.put("Pos", NbtUtils.writeBlockPos(entry.getKey()));
            info.putUUID("VillageId", entry.getValue().villageId());
            info.putInt("Animals", entry.getValue().transportAnimals());
            CompoundTag needs = new CompoundTag();
            entry.getValue().needs().forEach((id, count) -> needs.putInt(id.toString(), count));
            info.put("Needs", needs);
            infoList.add(info);
        }
        tag.put("MarketInfo", infoList);

        return tag;
    }

    public static VillageEconomySaveData load(CompoundTag tag, HolderLookup.Provider registries) {
        VillageEconomySaveData data = new VillageEconomySaveData();

        ListTag villageLinks = tag.getList("VillageLinks", Tag.TAG_COMPOUND);
        for (int i = 0; i < villageLinks.size(); i++) {
            CompoundTag link = villageLinks.getCompound(i);
            if (!link.hasUUID("VillageId")) continue;
            UUID id = link.getUUID("VillageId");
            int fallbackDay = link.getInt("LastUpdatedDay");

            data.preload(id, fallbackDay);
        }

        ListTag bellList = tag.getList("BellBindings", Tag.TAG_COMPOUND);
        for (int i = 0; i < bellList.size(); i++) {
            CompoundTag bellEntry = bellList.getCompound(i);
            BlockPos bellPos = NbtUtils.readBlockPos(bellEntry, "BellPos").orElse(null);
            if (bellPos != null && bellEntry.hasUUID("VillageId")) {
                UUID id = bellEntry.getUUID("VillageId");
                data.bellToVillageId.put(bellPos.immutable(), id);
                data.preload(id, 0);
            }
        }

        ListTag pendingList = tag.getList("PendingBellRebinds", Tag.TAG_COMPOUND);
        for (int i = 0; i < pendingList.size(); i++) {
            CompoundTag pendingEntry = pendingList.getCompound(i);
            BlockPos originPos = NbtUtils.readBlockPos(pendingEntry, "OriginPos").orElse(null);
            if (originPos != null && pendingEntry.hasUUID("VillageId")) {
                int brokenDay = pendingEntry.getInt("BrokenOnDay");
                data.pendingRebinds.add(new PendingBellRebind(
                        pendingEntry.getUUID("VillageId"),
                        originPos.immutable(),
                        brokenDay
                ));
            }
        }

        ListTag marketList = tag.getList("MarketPositions", Tag.TAG_INT_ARRAY);
        for (int i = 0; i < marketList.size(); i++) {
            int[] coords = marketList.getIntArray(i);
            if (coords.length == 3) {
                data.marketPositions.add(new BlockPos(coords[0], coords[1], coords[2]));
            }
        }

        ListTag infoList = tag.getList("MarketInfo", Tag.TAG_COMPOUND);
        for (int i = 0; i < infoList.size(); i++) {
            CompoundTag info = infoList.getCompound(i);
            BlockPos pos = NbtUtils.readBlockPos(info, "Pos").orElse(null);
            if (pos == null || !info.hasUUID("VillageId")) continue;
            Map<ResourceLocation, Integer> needs = new HashMap<>();
            CompoundTag needTag = info.getCompound("Needs");
            for (String key : needTag.getAllKeys()) {
                ResourceLocation id = ResourceLocation.tryParse(key);
                if (id != null) needs.put(id, needTag.getInt(key));
            }
            data.marketInfo.put(pos, new MarketInfo(info.getUUID("VillageId"), info.getInt("Animals"), Map.copyOf(needs)));
        }

        return data;
    }

    public void deleteVillage(UUID villageId) {
        if (villageId == null) return;
        unreadable.remove(villageId);
        boolean removedEconomy = economies.remove(villageId) != null;
        boolean removedBells = bellToVillageId.values().removeIf(id -> id.equals(villageId));
        boolean removedPending = pendingRebinds.removeIf(p -> p.villageId().equals(villageId));
        boolean removedFromDb = EconomyDatabaseManager.deleteVillage(villageId);
        if (removedEconomy || removedBells || removedPending || removedFromDb) {
            setDirty();
        }
    }
}