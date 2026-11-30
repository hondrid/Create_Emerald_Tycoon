package com.create.EmeraldTycoon.economy;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.npc.VillagerProfession;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class VillageEconomy 
{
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

    private final UUID villageId;
    private long emeraldFragments;
    private final Map<ResourceLocation, Integer> itemStock = new HashMap<>();
    private float comfortMultiplier = 1.0f;
    private MoodState moodState = MoodState.NORMAL;
    private int lastUpdatedDay;
    private int villagerCount;
    private int bedCount;

    public VillageEconomy(UUID villageId, int currentDay) {
        this.villageId = villageId;
        this.emeraldFragments = 0L;
        this.lastUpdatedDay = currentDay;
        this.villagerCount = 0;
        this.bedCount = 0;
    }

    private VillageEconomy(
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

    public UUID getVillageId() {
        return villageId;
    }

    public long getEmeraldFragments() {
        return emeraldFragments;
    }

    public void addEmeraldFragments(long amount) {
        if (amount > 0L) {
            this.emeraldFragments = saturatingAdd(this.emeraldFragments, amount);
        }
    }

    public boolean removeEmeraldFragments(long amount) {
        if (amount <= 0L) return true;
        if (this.emeraldFragments < amount) return false;
        this.emeraldFragments -= amount;
        return true;
    }

    public int getItemStock(ResourceLocation itemId) {
        return itemStock.getOrDefault(itemId, 0);
    }

    public void addItemStock(ResourceLocation itemId, int delta) {
        if (delta == 0) return;
        int next = Math.max(0, getItemStock(itemId) + delta);
        if (next == 0) {
            itemStock.remove(itemId);
        } else {
            itemStock.put(itemId, next);
        }
    }

    public boolean removeItemStock(ResourceLocation itemId, int amount) {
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

    public float getComfortMultiplier() {
        return comfortMultiplier;
    }

    public void setComfortMultiplier(float comfortMultiplier) {
        this.comfortMultiplier = Math.max(0.1f, comfortMultiplier);
    }

    public MoodState getMoodState() {
        return moodState;
    }

    public void setMoodState(MoodState moodState) {
        this.moodState = moodState != null ? moodState : MoodState.NORMAL;
    }

    public boolean areExportsBlocked() {
        return moodState.areExportsBlocked();
    }

    public int getLastUpdatedDay() {
        return lastUpdatedDay;
    }

    public void setLastUpdatedDay(int lastUpdatedDay) {
        this.lastUpdatedDay = lastUpdatedDay;
    }

    public int getVillagerCount() {
        return villagerCount;
    }

    public void setVillagerCount(int villagerCount) {
        this.villagerCount = Math.max(0, villagerCount);
    }

    public int getBedCount() {
        return bedCount;
    }

    public void setBedCount(int bedCount) {
        this.bedCount = Math.max(0, bedCount);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("VillageId", villageId);
        tag.putLong("EmeraldFragments", emeraldFragments);
        tag.putFloat("ComfortMultiplier", comfortMultiplier);
        tag.putString("MoodState", moodState.name());
        tag.putInt("LastUpdatedDay", lastUpdatedDay);
        tag.putInt("VillagerCount", villagerCount);
        tag.putInt("BedCount", bedCount);

        ListTag stockList = new ListTag();
        for (Map.Entry<ResourceLocation, Integer> entry : itemStock.entrySet()) {
            CompoundTag itemTag = new CompoundTag();
            itemTag.putString("Item", entry.getKey().toString());
            itemTag.putInt("Count", entry.getValue());
            stockList.add(itemTag);
        }
        tag.put("ItemStock", stockList);
        return tag;
    }

    public static VillageEconomy load(CompoundTag tag) {
        UUID id = tag.getUUID("VillageId");
        long fragments = tag.getLong("EmeraldFragments");
        float comfort = tag.contains("ComfortMultiplier", Tag.TAG_FLOAT)
                ? tag.getFloat("ComfortMultiplier") : 1.0f;
        MoodState mood = MoodState.fromName(tag.getString("MoodState"));
        int day = tag.getInt("LastUpdatedDay");
        int villagers = tag.getInt("VillagerCount");
        int beds = tag.getInt("BedCount");

        VillageEconomy economy = new VillageEconomy(id, fragments, comfort, mood, day, villagers, beds);
        ListTag stockList = tag.getList("ItemStock", Tag.TAG_COMPOUND);
        for (int i = 0; i < stockList.size(); i++) {
            CompoundTag itemTag = stockList.getCompound(i);
            ResourceLocation itemId = ResourceLocation.tryParse(itemTag.getString("Item"));
            int count = itemTag.getInt("Count");
            if (itemId != null && count > 0) {
                economy.itemStock.put(itemId, count);
            }
        }
        return economy;
    }

    private static long saturatingAdd(long a, long b) {
        long sum = a + b;
        return ((a ^ sum) & (b ^ sum)) < 0L ? Long.MAX_VALUE : sum;
    }

	public Map<VillagerProfession, Integer> getTrackedItems() {
		// TODO Auto-generated method stub
		return null;
	}
	
}