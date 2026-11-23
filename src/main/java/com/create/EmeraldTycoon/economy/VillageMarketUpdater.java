package com.create.EmeraldTycoon.economy;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class VillageMarketUpdater 
{
    private static final double CENSUS_RADIUS = 64.0;
    // Cap catch-up simulation to 30 in-game days so long chunk unloads don't stall the server
    private static final int MAX_CATCHUP_DAYS = 30;

    private VillageMarketUpdater() {}

    /**
     * Checks if one or more Minecraft days have passed since {@code economy.getLastUpdatedDay()}.
     * If so, scans local villagers, recalculates comfort, and simulates daily consumption/production.
     *
     * @return true if an update occurred and SavedData was dirtied
     */
    public static boolean runLazyUpdateIfNeeded(ServerLevel level, BlockPos marketPos, VillageEconomy economy) {
        int currentDay = (int) (level.getDayTime() / 24000L);
        int lastDay = economy.getLastUpdatedDay();

        // Always allow an immediate initial census if the market was just placed (villagerCount == 0)
        int elapsedDays = currentDay - lastDay;
        if (elapsedDays <= 0 && economy.getVillagerCount() > 0) {
            return false;
        }

        int simulatedDays = Math.min(Math.max(1, elapsedDays), MAX_CATCHUP_DAYS);

        // 1. Scan village census around the market
        Map<VillagerProfession, Integer> census = scanVillageCensus(level, marketPos);
        int totalVillagers = census.values().stream().mapToInt(Integer::intValue).sum();
        economy.setVillagerCount(totalVillagers);

        // 2. Sample biome at the market block
        Holder<Biome> biome = level.getBiome(marketPos);
        MarketCategory.BiomeMultipliers biomeMults = MarketCategory.BiomeMultipliers.fromBiome(biome);

        // 3. Simulate each elapsed day: villagers consume food & trickle-produce profession goods
        for (int d = 0; d < simulatedDays; d++) {
            simulateSingleDay(economy, census, totalVillagers, biomeMults);
        }

        // 4. Recompute comfort from remaining food reserves vs villager population
        int totalFood = countStoredFoodUnits(economy);
        float newComfort = MarketPricingEngine.calculateComfortMultiplier(totalFood, totalVillagers);
        economy.setComfortMultiplier(newComfort);

        // 5. Stamp current day and persist
        economy.setLastUpdatedDay(currentDay);
        VillageEconomySaveData.get(level).markEconomyDirty();
        return true;
    }

    public static Map<VillagerProfession, Integer> scanVillageCensus(ServerLevel level, BlockPos center) {
        AABB box = new AABB(center).inflate(CENSUS_RADIUS);
        List<Villager> villagers = level.getEntitiesOfClass(Villager.class, box, v -> v.isAlive() && !v.isBaby());

        Map<VillagerProfession, Integer> census = new HashMap<>();
        for (Villager villager : villagers) {
            VillagerProfession prof = villager.getVillagerData().getProfession();
            census.merge(prof, 1, Integer::sum);
        }
        return census;
    }

    private static void simulateSingleDay(
            VillageEconomy economy,
            Map<VillagerProfession, Integer> census,
            int totalVillagers,
            MarketCategory.BiomeMultipliers biomeMults
    ) {
        // Daily food consumption: each villager consumes up to 2 food units per day from stock
        int foodNeeded = totalVillagers * 2;
        if (foodNeeded > 0) {
            consumeFoodFromStock(economy, foodNeeded);
        }

        // Daily passive profession output (scaled inversely by biome scarcity: lower scarcity = higher local yield)
        int farmers = census.getOrDefault(VillagerProfession.FARMER, 0);
        if (farmers > 0) {
            int yield = Math.max(1, Math.round(farmers * 3.0f / biomeMults.foodScarcity()));
            economy.addItemStock(BuiltInRegistries.ITEM.getKey(Items.BREAD), yield);
        }

        int masons = census.getOrDefault(VillagerProfession.MASON, 0);
        if (masons > 0) {
            int yield = Math.max(1, Math.round(masons * 4.0f / biomeMults.resourceScarcity()));
            economy.addItemStock(BuiltInRegistries.ITEM.getKey(Items.COBBLESTONE), yield);
        }

        int librarians = census.getOrDefault(VillagerProfession.LIBRARIAN, 0);
        if (librarians > 0) {
            int yield = Math.max(1, Math.round(librarians * 2.0f / biomeMults.goodsScarcity()));
            economy.addItemStock(BuiltInRegistries.ITEM.getKey(Items.PAPER), yield);
        }
    }

    private static void consumeFoodFromStock(VillageEconomy economy, int unitsToConsume) {
        int remaining = unitsToConsume;
        // Iterate over a snapshot of keys to safely decrement stock
        for (ResourceLocation itemId : List.copyOf(economy.getAllItemStock().keySet())) {
            if (remaining <= 0) break;
            Item item = BuiltInRegistries.ITEM.get(itemId);
            if (MarketCategory.classify(new ItemStack(item)) != MarketCategory.FOOD) continue;

            int available = economy.getItemStock(itemId);
            int taken = Math.min(available, remaining);
            economy.removeItemStock(itemId, taken);
            remaining -= taken;
        }
    }

    private static int countStoredFoodUnits(VillageEconomy economy) {
        int total = 0;
        for (Map.Entry<ResourceLocation, Integer> entry : economy.getAllItemStock().entrySet()) {
            Item item = BuiltInRegistries.ITEM.get(entry.getKey());
            if (MarketCategory.classify(new ItemStack(item)) == MarketCategory.FOOD) {
                total += entry.getValue();
            }
        }
        return total;
    }
}