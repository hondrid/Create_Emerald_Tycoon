package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.economy.db.EconomyDatabase;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.npc.VillagerProfession;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class VillageEconomy {

    public enum MoodState {
        NORMAL(1.00f, 1.00f, false),
        FESTIVAL(0.75f, 1.15f, false),
        PROTESTING_RIOT(1.35f, 0.85f, true),
        VIOLENT_RIOT(1.60f, 0.65f, true);

        private final float priceMultiplier;
        private final float comfortModifier;
        private final boolean exportsBlocked;

        MoodState(float priceMultiplier, float comfortModifier, boolean exportsBlocked) {
            this.priceMultiplier = priceMultiplier;
            this.comfortModifier = comfortModifier;
            this.exportsBlocked = exportsBlocked;
        }

        public float priceMultiplier() {
            return priceMultiplier;
        }

        public float comfortModifier() {
            return comfortModifier;
        }

        public boolean areExportsBlocked() {
            return exportsBlocked;
        }

        public static MoodState fromName(String name) {
            if (name == null || name.isBlank()) {
                return NORMAL;
            }
            try {
                return MoodState.valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return NORMAL;
            }
        }
    }

    private boolean stateDirty;
    private final UUID villageId;
    private long emeraldFragments;
    private final Map<ResourceLocation, Integer> itemStock = new HashMap<>();
    private final Set<ResourceLocation> dirtyItems = new HashSet<>();
    private final Map<UUID, ResourceLocation> jobAssignments = new HashMap<>();
    private float comfortMultiplier = 1.0f;
    private MoodState moodState = MoodState.NORMAL;
    private int lastUpdatedDay;
    private int villagerCount;
    private int bedCount;
    
    private Map<ResourceLocation, Integer> needTargets = Map.of();
    private long needsTick = -1L;
    private long censusTick = -1L;

    public VillageEconomy(UUID villageId, int currentDay) {
        this.villageId = villageId;
        this.emeraldFragments = 0L;
        this.lastUpdatedDay = currentDay;
        this.villagerCount = 0;
        this.bedCount = 0;
        this.stateDirty = true;
    }

    public VillageEconomy(
            UUID villageId,
            long emeraldFragments,
            float comfortMultiplier,
            MoodState moodState,
            int lastUpdatedDay,
            int villagerCount,
            int bedCount
    ) {
        this.villageId = villageId;
        this.emeraldFragments = Math.max(0L, emeraldFragments);
        this.comfortMultiplier = Math.max(0.1f, comfortMultiplier);
        this.moodState = moodState != null ? moodState : MoodState.NORMAL;
        this.lastUpdatedDay = lastUpdatedDay;
        this.villagerCount = Math.max(0, villagerCount);
        this.bedCount = Math.max(0, bedCount);
    }

    @Nullable
    public static VillageEconomy loadFromDatabase(UUID villageId, int fallbackDay) {
        EconomyDatabase db = EconomyDatabaseManager.get();
        if (db == null) {
            return null;
        }
        try {
            EconomyDatabase.VillageStateRow state = db.getVillageState(villageId);
            if (state == null) {
                return null;
            }
            VillageEconomy economy = new VillageEconomy(
                    villageId,
                    state.emeraldFragments(),
                    state.comfortMultiplier(),
                    MoodState.fromName(state.moodState()),
                    state.lastUpdatedDay() > 0 ? state.lastUpdatedDay() : fallbackDay,
                    state.villagerCount(),
                    state.bedCount()
            );
            economy.itemStock.putAll(db.loadItems(villageId));
            economy.jobAssignments.putAll(db.loadJobAssignments(villageId));
            return economy;
        } catch (Exception ignored) {
            return null;
        }
    }

    public void syncToDatabase() {
        EconomyDatabaseManager.syncVillageToDatabase(this);
    }

    public UUID getVillageId() {
        return villageId;
    }

    public long getEmeraldFragments() {
        return emeraldFragments;
    }

    public void addEmeraldFragments(long amount) {
        if (amount <= 0L) return;
    	long sum = this.emeraldFragments + amount;
    	emeraldFragments = sum < 0L ? Long.MAX_VALUE : sum;
        setDirty(); 
    }

    public boolean removeEmeraldFragments(long amount) {
        if (amount <= 0L) return true;
        if (this.emeraldFragments < amount) return false;
        this.emeraldFragments -= amount;
        setDirty();
        return true;
    }

    public int getItemStock(ResourceLocation itemId) {
        return itemStock.getOrDefault(itemId, 0);
    }

    public void addItemStock(ResourceLocation itemId, int delta) {
    	dirtyItems.add(itemId);
        if (delta == 0) return;
        int next = Math.max(0, getItemStock(itemId) + delta);
        if (next == 0) {
            itemStock.remove(itemId);
        } else {
            itemStock.put(itemId, next);
        }
    }

    public boolean removeItemStock(ResourceLocation itemId, int amount) {
    	dirtyItems.add(itemId);
        if (amount <= 0) return true;
        int current = getItemStock(itemId);
        if (current < amount) return false;
        int next = current - amount;
        if (next == 0) {
            itemStock.remove(itemId);
        } else {
            itemStock.put(itemId, next);
        }
        return true;
    }

    public Map<ResourceLocation, Integer> getAllItemStock() {
        return Collections.unmodifiableMap(itemStock);
    }

    /** What this villager was told to produce each day, or null for the random pick. */
    @Nullable
    public ResourceLocation getJobAssignment(UUID villagerId) {
        return jobAssignments.get(villagerId);
    }

    /** Stores the choice right away; null goes back to a random pick. */
    public void setJobAssignment(UUID villagerId, @Nullable ResourceLocation itemId) {
        if (itemId == null) {
            jobAssignments.remove(villagerId);
        } else {
            jobAssignments.put(villagerId, itemId);
        }
        EconomyDatabaseManager.saveJobAssignment(villageId, villagerId, itemId);
    }

    public float getComfortMultiplier() {
        return comfortMultiplier;
    }

    public void setComfortMultiplier(float comfortMultiplier) {
        this.comfortMultiplier = Math.max(0.1f, comfortMultiplier);
        setDirty();
    }

    public MoodState getMoodState() {
        return moodState;
    }

    public void setMoodState(MoodState moodState) {
        this.moodState = moodState != null ? moodState : MoodState.NORMAL;
        setDirty();
    }

    public boolean areExportsBlocked() {
        return moodState.areExportsBlocked();
    }

    public int getLastUpdatedDay() {
        return lastUpdatedDay;
    }

    public void setLastUpdatedDay(int lastUpdatedDay) {
        this.lastUpdatedDay = lastUpdatedDay;
        setDirty();
    }

    public int getVillagerCount() {
        return villagerCount;
    }

    public void setVillagerCount(int villagerCount) {
        this.villagerCount = Math.max(0, villagerCount);
        setDirty();
    }

    public int getBedCount() {
        return bedCount;
    }

    public void setBedCount(int bedCount) {
        this.bedCount = Math.max(0, bedCount);
        setDirty();
    }

    public Map<VillagerProfession, Integer> getTrackedItems() {
        return Collections.emptyMap();
    }
    
    public boolean isDirty() { 
    	return stateDirty || !dirtyItems.isEmpty(); 
    }
    public boolean isStateDirty() { 
    	return stateDirty; 
    }
    
    public void setDirty()
    {
    	if(!stateDirty)
    	{
    		stateDirty = true;
    	}
    }
    
    public int getNeedTarget(ResourceLocation itemId) {
        if (itemId == null) {
            return 0;
        }
        return needTargets.getOrDefault(itemId, 0);
    }

    public Map<ResourceLocation, Integer> getNeedTargets() {
        return needTargets;
    }

    public long getCensusTick() {
        return censusTick;
    }

    public void setCensusTick(long censusTick) {
        this.censusTick = censusTick;
    }

    public long getNeedsTick() {
        return needsTick;
    }

    public void setNeeds(Map<ResourceLocation, Integer> targets, long tick) {
        this.needTargets = targets != null ? Map.copyOf(targets) : Map.of();
        this.needsTick = tick;
    }
    
    public Map<ResourceLocation, Integer> snapshotDirtyItems() {
        Map<ResourceLocation, Integer> out = new HashMap<>(dirtyItems.size());
        for (ResourceLocation id : dirtyItems) {
            out.put(id, itemStock.getOrDefault(id, 0));
        }
        return out;
    }

    public void clearDirty() {
        stateDirty = false;
        dirtyItems.clear();
    }
}