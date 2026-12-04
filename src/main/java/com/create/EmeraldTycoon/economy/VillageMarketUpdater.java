package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.monster.Pillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class VillageMarketUpdater {
    private VillageMarketUpdater() {}

    /**
     * Runs lazy daily catch-up if needed.
     * Returns {@code true} if the village remains active, or {@code false} if it had zero
     * villagers and was deleted.
     */
    public static boolean runLazyUpdateIfNeeded(ServerLevel level, BlockPos marketPos, VillageEconomy economy) {
        int currentDay = (int) (level.getDayTime() / 24000L);
        int lastDay = economy.getLastUpdatedDay();

        int elapsedDays = currentDay - lastDay;
        if (elapsedDays <= 0 && economy.getVillagerCount() > 0) {
            return true;
        }

        EconomyDatabaseManager.initialize();
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        Map<VillagerProfession, Integer> census = scanVillageCensus(level, marketPos);
        int totalVillagers = census.values().stream().mapToInt(Integer::intValue).sum();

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

        refreshComfortAndMood(level, economy);
        VillageEconomy.MoodState newMood = economy.getMoodState();

        if (newMood == VillageEconomy.MoodState.VIOLENT_RIOT && elapsedDays > 0) {
            applyViolentRiotEffects(level, marketPos, totalVillagers);
            Map<VillagerProfession, Integer> postRiotCensus = scanVillageCensus(level, marketPos);
            int remainingVillagers = postRiotCensus.values().stream().mapToInt(Integer::intValue).sum();
            if (remainingVillagers <= 0) {
                saveData.deleteVillage(economy.getVillageId());
                return false;
            }
            economy.setVillagerCount(remainingVillagers);
            refreshComfortAndMood(level, economy);
        }

        economy.setLastUpdatedDay(currentDay);
        EconomyDatabaseManager.syncVillageToDatabase(economy);
        saveData.markEconomyDirty();
        return true;
    }

    /**
     * Recomputes comfort multiplier and mood state from current food stock, total stock,
     * villager population, and bed count. Used both during daily rollovers and immediately
     * after player food-relief sales so villages can recover from protest states mid-day.
     */
    public static VillageEconomy.MoodState refreshComfortAndMood(ServerLevel level, VillageEconomy economy) {
        int totalFood = countStoredUnitsForCategory(economy, MarketCategory.FOOD);
        int totalStock = countAllStoredUnits(economy);
        int totalVillagers = Math.max(0, economy.getVillagerCount());
        int bedCount = Math.max(0, economy.getBedCount());

        float newComfort = MarketPricingEngine.calculateComfortMultiplier(
                totalFood, totalStock, totalVillagers, bedCount
        );
        economy.setComfortMultiplier(newComfort);

        int currentDay = (int) (level.getDayTime() / 24000L);
        long daySeed = economy.getVillageId().getMostSignificantBits() ^ ((long) currentDay * 341873128712L);
        VillageEconomy.MoodState newMood = MarketPricingEngine.determineMoodState(
                newComfort, totalVillagers, bedCount, daySeed
        );
        economy.setMoodState(newMood);
        return newMood;
    }

    /**
     * Syncs the economy to SQLite and pushes full market state (including biome and daily
     * category demand multipliers) to any player currently viewing this market's menu.
     */
    public static void pushMarketSync(
            ServerLevel level,
            BlockPos marketPos,
            @Nullable VillageEconomy economy,
            String statusMessage
    ) {
        if (economy == null) {
            return;
        }
        EconomyDatabaseManager.syncVillageToDatabase(economy);
        MarketCategory.BiomeMultipliers biomeMults = BiomePriceManager.resolve(level.getBiome(marketPos));
        Map<VillagerProfession, Integer> census = scanVillageCensus(level, marketPos);

        for (ServerPlayer player : level.players()) {
            if (player.containerMenu instanceof GeneralMarketMenu menu && menu.getMarketPos().equals(marketPos)) {
                menu.populateVillageGoods(level, economy);
                menu.syncToPlayer(player, economy, census, biomeMults, statusMessage);
            }
        }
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

    public static int countStoredUnitsForCategory(VillageEconomy economy, MarketCategory targetCategory) {
        int total = 0;
        for (Map.Entry<ResourceLocation, Integer> entry : economy.getAllItemStock().entrySet()) {
            Item item = BuiltInRegistries.ITEM.get(entry.getKey());
            if (MarketCategory.classify(new ItemStack(item)) == targetCategory) {
                total += entry.getValue();
            }
        }
        return total;
    }
    
    public record VillagerTradeRecord(
            int offerIndex,
            ResourceLocation buyAItemId,
            int buyACount,
            @Nullable ResourceLocation buyBItemId,
            int buyBCount,
            ResourceLocation sellItemId,
            int sellCount,
            int maxUses,
            int usesRemaining,
            float priceMultiplier,
            int xpReward
    ) {}

    public record VillageVillagerSnapshot(
            UUID villagerUuid,
            UUID villageId,
            ResourceLocation professionId,
            int level,
            int lastSeenDay,
            List<VillagerTradeRecord> trades
    ) {
        public static VillageVillagerSnapshot capture(Villager villager, UUID villageId, int currentDay) {
            VillagerData data = villager.getVillagerData();
            ResourceLocation profId = BuiltInRegistries.VILLAGER_PROFESSION.getKey(data.getProfession());
            MerchantOffers offers = villager.getOffers();
            List<VillagerTradeRecord> captured = new ArrayList<>(offers.size());

            for (int i = 0; i < offers.size(); i++) {
                MerchantOffer offer = offers.get(i);
                ItemStack costA = offer.getCostA();
                ItemStack costB = offer.getCostB();
                ItemStack result = offer.getResult();
                if (costA.isEmpty() || result.isEmpty()) continue;

                ResourceLocation buyAId = BuiltInRegistries.ITEM.getKey(costA.getItem());
                ResourceLocation buyBId = !costB.isEmpty() ? BuiltInRegistries.ITEM.getKey(costB.getItem()) : null;
                int buyBCount = !costB.isEmpty() ? costB.getCount() : 0;
                ResourceLocation sellId = BuiltInRegistries.ITEM.getKey(result.getItem());
                int remaining = Math.max(0, offer.getMaxUses() - offer.getUses());

                captured.add(new VillagerTradeRecord(
                        i,
                        buyAId,
                        costA.getCount(),
                        buyBId,
                        buyBCount,
                        sellId,
                        result.getCount(),
                        offer.getMaxUses(),
                        remaining,
                        offer.getPriceMultiplier(),
                        offer.getXp()
                ));
            }

            return new VillageVillagerSnapshot(
                    villager.getUUID(),
                    villageId,
                    profId,
                    data.getLevel(),
                    currentDay,
                    captured
            );
        }
    }
  

    public static int countAllStoredUnits(VillageEconomy economy) {
        int total = 0;
        for (int count : economy.getAllItemStock().values()) {
            total += count;
        }
        return total;
    }
}