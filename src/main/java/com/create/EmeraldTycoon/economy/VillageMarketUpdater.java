package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.diplomacy.Travellers;
import com.create.EmeraldTycoon.diplomacy.TripSavedData;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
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

    private static final long CENSUS_REFRESH_TICKS = 400L;

    /**
     * Keeps village stats current: recounts villagers and beds at most every 20 s and runs the daily
     * catch-up when the day changes. Returns {@code false} if the village died out and was deleted.
     */
    public static boolean runLazyUpdateIfNeeded(ServerLevel level, BlockPos marketPos, VillageEconomy economy) {
        int currentDay = (int) (level.getDayTime() / 24000L);
        int elapsedDays = currentDay - economy.getLastUpdatedDay();
        long now = level.getGameTime();
        boolean stale = economy.getCensusTick() < 0L || now - economy.getCensusTick() >= CENSUS_REFRESH_TICKS;
        if (elapsedDays == 0 && !stale) {
            return true;
        }
        // A half-loaded village looks empty, so wait until every villager can be seen
        if (!isCensusAreaLoaded(level, marketPos)) {
            return true;
        }
        economy.setCensusTick(now);

        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        Map<VillagerProfession, Integer> census = scanVillageCensus(level, marketPos);
        economy.setCensus(census, now);
        int villagers = census.values().stream().mapToInt(Integer::intValue).sum();
        if (villagers == 0) {
            // Everyone being on the road is not the same as the village dying out
            if (TripSavedData.get(level).hasTripFrom(economy.getVillageId())) {
                return true;
            }
            if (hasAnyVillager(level, marketPos)) {
                return true; // only babies left, keep the old numbers
            }
            // Only a village that had people can die out; a new empty one is left alone
            if (economy.getVillagerCount() > 0) {
                saveData.deleteVillage(economy.getVillageId());
                return false;
            }
        }

        // The first count is the starting point: no catch-up and no riot damage for unseen days
        boolean firstCensus = economy.getVillagerCount() == 0 && villagers > 0;
        economy.setVillagerCount(villagers);
        economy.setBedCount(scanBedCount(level, marketPos));
        VillageNeeds.refreshIfStale(level, marketPos, economy);
        VillagerCare.updateVillageModifiers(economy, VillagerRoster.nearby(level, marketPos));
        if (level.dimension() == Level.OVERWORLD) {
            saveData.recordMarketCensus(marketPos, economy.getVillageId(),
                    Travellers.transportAnimals(level, marketPos).size(), economy.getNeedTargets());
        }

        if (elapsedDays != 0 || firstCensus) {
            boolean dayPassed = elapsedDays > 0 && !firstCensus;
            if (dayPassed) {
                MarketCategory.BiomeMultipliers biomeMults = BiomePriceManager.resolve(level.getBiome(marketPos));
                int days = Math.min(elapsedDays, EmeraldTycoonConfig.MAX_CATCHUP_DAYS.get());
                List<Villager> workers = VillagerRoster.nearby(level, marketPos);
                for (int d = 0; d < days; d++) {
                    DailyVillageEconomy.simulateDay(level, economy, workers, biomeMults, currentDay - days + d + 1,
                            d == days - 1);
                }
                VillagerCare.updateVillageModifiers(economy, workers);
            }
            economy.setLastUpdatedDay(currentDay);

            VillageEconomy.MoodState mood = refreshComfortAndMood(level, economy);
            if (dayPassed) {
                VillagerLog.recordVillageMood(level, marketPos, economy, mood, currentDay);
            }
            if (dayPassed && mood == VillageEconomy.MoodState.VIOLENT_RIOT
                    && EmeraldTycoonConfig.VIOLENT_RIOT_EFFECTS.get()) {
                applyViolentRiotEffects(level, marketPos, villagers);
                Map<VillagerProfession, Integer> survivors = scanVillageCensus(level, marketPos);
                economy.setCensus(survivors, now);
                int remaining = survivors.values().stream().mapToInt(Integer::intValue).sum();
                if (remaining == 0 && !hasAnyVillager(level, marketPos)
                        && !TripSavedData.get(level).hasTripFrom(economy.getVillageId())) {
                    saveData.deleteVillage(economy.getVillageId());
                    return false;
                }
                economy.setVillagerCount(remaining);
                refreshComfortAndMood(level, economy);
            }
        }

        saveData.markEconomyDirty();
        return true;
    }

    private static boolean isCensusAreaLoaded(ServerLevel level, BlockPos center) {
        int radius = (int) Math.ceil(EmeraldTycoonConfig.CENSUS_RADIUS.get());
        for (int x = (center.getX() - radius) >> 4; x <= (center.getX() + radius) >> 4; x++) {
            for (int z = (center.getZ() - radius) >> 4; z <= (center.getZ() + radius) >> 4; z++) {
                if (!level.areEntitiesLoaded(ChunkPos.asLong(x, z))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean hasAnyVillager(ServerLevel level, BlockPos center) {
        AABB box = new AABB(center).inflate(EmeraldTycoonConfig.CENSUS_RADIUS.get());
        return !level.getEntitiesOfClass(Villager.class, box, Villager::isAlive).isEmpty();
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
        newComfort = Mth.clamp(newComfort + economy.getFoodBonus() - economy.getHealthPenalty(), 0.50f, 1.60f);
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
    }*/

    public static Map<VillagerProfession, Integer> scanVillageCensus(ServerLevel level, BlockPos center) {
        double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
        AABB box = new AABB(center).inflate(radius);
        List<Villager> villagers = level.getEntitiesOfClass(Villager.class, box,
                v -> v.isAlive() && !v.isBaby() && !Travellers.isTraveller(v));

        Map<VillagerProfession, Integer> census = new HashMap<>();
        for (Villager villager : villagers) {
            VillagerProfession prof = villager.getVillagerData().getProfession();
            census.merge(prof, 1, Integer::sum);
        }
        return census;
    }

    /** The village's last census, rescanned only when it is older than {@code CENSUS_REFRESH_TICKS}. */
    public static Map<VillagerProfession, Integer> recentCensus(ServerLevel level, BlockPos center,
                                                                VillageEconomy economy) {
        long now = level.getGameTime();
        if (economy.getCensusScanTick() < 0L || now - economy.getCensusScanTick() >= CENSUS_REFRESH_TICKS) {
            economy.setCensus(scanVillageCensus(level, center), now);
        }
        return economy.getCensus();
    }

    public static int scanBedCount(ServerLevel level, BlockPos center) {
        // Each bed registers one HOME point of interest
        int radius = (int) Math.ceil(EmeraldTycoonConfig.CENSUS_RADIUS.get());
        return (int) level.getPoiManager().getCountInRange(
                type -> type.is(PoiTypes.HOME), center, radius, PoiManager.Occupancy.ANY);
    }

    private static void applyViolentRiotEffects(ServerLevel level, BlockPos center, int villagerCount) {
        double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
        AABB box = new AABB(center).inflate(radius);
        List<Villager> villagers = level.getEntitiesOfClass(Villager.class, box,
                v -> v.isAlive() && !v.isBaby() && !Travellers.isTraveller(v));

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

    public static int countStoredUnitsForCategory(VillageEconomy economy, MarketCategory targetCategory) {
        int total = 0;
        for (Map.Entry<ResourceLocation, Integer> entry : economy.getAllItemStock().entrySet()) {
            Item item = BuiltInRegistries.ITEM.get(entry.getKey());
            if (PriceCatalog.categoryOf(new ItemStack(item)) == targetCategory) {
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