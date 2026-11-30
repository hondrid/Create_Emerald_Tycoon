package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Pillager;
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

public final class VillageMarketUpdater {
    private VillageMarketUpdater() {}

    /**
     * Runs lazy daily catch-up if needed.
     * Returns {@code true} if the village remains active, or {@code false} if it had zero
     * villagers and was deleted from {@link VillageEconomySaveData}.
     */
    public static boolean runLazyUpdateIfNeeded(ServerLevel level, BlockPos marketPos, VillageEconomy economy) {
        int currentDay = (int) (level.getDayTime() / 24000L);
        int lastDay = economy.getLastUpdatedDay();

        int elapsedDays = currentDay - lastDay;
        if (elapsedDays <= 0 && economy.getVillagerCount() > 0) {
            return true;
        }

        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        Map<VillagerProfession, Integer> census = scanVillageCensus(level, marketPos);
        int totalVillagers = census.values().stream().mapToInt(Integer::intValue).sum();

        // Zero-villager rule: remove the village from the database when no villagers remain
        if (totalVillagers <= 0) {
            saveData.deleteVillage(economy.getVillageId());
            return false;
        }

        int bedCount = scanBedCount(level, marketPos);
        economy.setVillagerCount(totalVillagers);
        economy.setBedCount(bedCount);

        int maxCatchup = EmeraldTycoonConfig.MAX_CATCHUP_DAYS.get();
        int simulatedDays = Math.min(Math.max(1, elapsedDays), maxCatchup);

        Holder<Biome> biome = level.getBiome(marketPos);
        MarketCategory.BiomeMultipliers biomeMults = MarketCategory.BiomeMultipliers.fromBiome(biome);

        for (int d = 0; d < simulatedDays; d++) {
            simulateSingleDay(economy, census, totalVillagers, biomeMults);
        }

        int totalFood = countStoredUnitsForCategory(economy, MarketCategory.FOOD);
        int totalStock = countAllStoredUnits(economy);
        float newComfort = MarketPricingEngine.calculateComfortMultiplier(
                totalFood, totalStock, totalVillagers, bedCount
        );
        economy.setComfortMultiplier(newComfort);

        long daySeed = economy.getVillageId().getMostSignificantBits() ^ ((long) currentDay * 341873128712L);
        VillageEconomy.MoodState newMood = MarketPricingEngine.determineMoodState(
                newComfort, totalVillagers, bedCount, daySeed
        );
        economy.setMoodState(newMood);

        if (newMood == VillageEconomy.MoodState.VIOLENT_RIOT && elapsedDays > 0) {
            applyViolentRiotEffects(level, marketPos, totalVillagers);
            // Re-scan after riot conversions/spawns
            Map<VillagerProfession, Integer> postRiotCensus = scanVillageCensus(level, marketPos);
            int remainingVillagers = postRiotCensus.values().stream().mapToInt(Integer::intValue).sum();
            if (remainingVillagers <= 0) {
                saveData.deleteVillage(economy.getVillageId());
                return false;
            }
            economy.setVillagerCount(remainingVillagers);
        }

        economy.setLastUpdatedDay(currentDay);
        saveData.markEconomyDirty();
        return true;
    }

    public static Map<VillagerProfession, Integer> scanVillageCensus(ServerLevel level, BlockPos center) {
        double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
        AABB box = new AABB(center).inflate(radius);
        List<Villager> villagers = level.getEntitiesOfClass(Villager.class, box, v -> v.isAlive() && !v.isBaby());

        Map<VillagerProfession, Integer> census = new HashMap<>();
        for (Villager villager : villagers) {
            VillagerProfession prof = villager.getVillagerData().getProfession();
            census.merge(prof, 1, Integer::sum);
        }
        return census;
    }

    public static int scanBedCount(ServerLevel level, BlockPos center) {
        int radius = (int) Math.ceil(EmeraldTycoonConfig.CENSUS_RADIUS.get());
        int verticalRadius = Math.min(24, Math.max(8, radius / 2));
        int beds = 0;

        for (BlockPos pos : BlockPos.betweenClosed(
                center.offset(-radius, -verticalRadius, -radius),
                center.offset(radius, verticalRadius, radius)
        )) {
            if (!level.isLoaded(pos)) continue;
            if (level.getBlockState(pos).is(BlockTags.BEDS)) {
                beds++;
            }
        }

        // Each bed is 2 blocks long (foot + head), so divide by 2 and round up
        return (beds + 1) / 2;
    }

    private static void simulateSingleDay(
            VillageEconomy economy,
            Map<VillagerProfession, Integer> census,
            int totalVillagers,
            MarketCategory.BiomeMultipliers biomeMults
    ) {
        int foodNeeded = totalVillagers * 2;
        if (foodNeeded > 0) {
            consumeFoodFromStock(economy, foodNeeded);
        }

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

    private static void applyViolentRiotEffects(ServerLevel level, BlockPos center, int villagerCount) {
        double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
        AABB box = new AABB(center).inflate(radius);
        List<Villager> villagers = level.getEntitiesOfClass(Villager.class, box, v -> v.isAlive() && !v.isBaby());

        // Convert up to ~20% of nearby villagers (at least 1 if >= 3 villagers) into Pillagers
        int toConvert = villagerCount >= 3 ? Math.max(1, villagers.size() / 5) : 0;
        int converted = 0;
        for (Villager villager : villagers) {
            if (converted >= toConvert) break;
            Pillager pillager = villager.convertTo(EntityType.PILLAGER, false);
            if (pillager != null) {
                pillager.finalizeSpawn(level, level.getCurrentDifficultyAt(pillager.blockPosition()), MobSpawnType.CONVERSION, null);
                converted++;
            }
        }

        // Spawn a small wave of additional Pillagers near the market perimeter
        int spawnCount = Math.min(4, Math.max(1, villagerCount / 6));
        for (int i = 0; i < spawnCount; i++) {
            double angle = (level.random.nextDouble() * Math.PI * 2.0);
            int dist = 10 + level.random.nextInt(10);
            int sx = center.getX() + (int) Math.round(Math.cos(angle) * dist);
            int sz = center.getZ() + (int) Math.round(Math.sin(angle) * dist);
            BlockPos spawnPos = new BlockPos(sx, center.getY(), sz);

            Pillager raider = EntityType.PILLAGER.create(level);
            if (raider != null) {
                raider.moveTo(spawnPos.getX() + 0.5, spawnPos.getY(), spawnPos.getZ() + 0.5, level.random.nextFloat() * 360.0f, 0.0f);
                raider.finalizeSpawn(level, level.getCurrentDifficultyAt(spawnPos), MobSpawnType.EVENT, null);
                level.addFreshEntity(raider);
            }
        }
    }

    private static void consumeFoodFromStock(VillageEconomy economy, int unitsToConsume) {
        int remaining = unitsToConsume;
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

    private static int countStoredUnitsForCategory(VillageEconomy economy, MarketCategory targetCategory) {
        int total = 0;
        for (Map.Entry<ResourceLocation, Integer> entry : economy.getAllItemStock().entrySet()) {
            Item item = BuiltInRegistries.ITEM.get(entry.getKey());
            if (MarketCategory.classify(new ItemStack(item)) == targetCategory) {
                total += entry.getValue();
            }
        }
        return total;
    }

    private static int countAllStoredUnits(VillageEconomy economy) {
        int total = 0;
        for (int count : economy.getAllItemStock().values()) {
            total += count;
        }
        return total;
    }
}