package com.create.EmeraldTycoon.economy;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class VillageEconomy 
{
    private final UUID villageId;
    private long emeraldFragments;
    private final Map<ResourceLocation, Integer> itemStock = new HashMap<>();
    private float comfortMultiplier = 1.0f;
    private int lastUpdatedDay;
    private int villagerCount;

    public VillageEconomy(UUID villageId, int currentDay) 
    {
        this.villageId = villageId;
        this.emeraldFragments = 0L;
        this.lastUpdatedDay = currentDay;
        this.villagerCount = 0;
    }

    private VillageEconomy(UUID villageId, long emeraldFragments, float comfortMultiplier,
                           int lastUpdatedDay, int villagerCount) {
        this.villageId = villageId;
        this.emeraldFragments = Math.max(0L, emeraldFragments);
        this.comfortMultiplier = comfortMultiplier;
        this.lastUpdatedDay = lastUpdatedDay;
        this.villagerCount = Math.max(0, villagerCount);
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

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("VillageId", villageId);
        tag.putLong("EmeraldFragments", emeraldFragments);
        tag.putFloat("ComfortMultiplier", comfortMultiplier);
        tag.putInt("LastUpdatedDay", lastUpdatedDay);
        tag.putInt("VillagerCount", villagerCount);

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
        int day = tag.getInt("LastUpdatedDay");
        int villagers = tag.getInt("VillagerCount");

        VillageEconomy economy = new VillageEconomy(id, fragments, comfort, day, villagers);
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
}