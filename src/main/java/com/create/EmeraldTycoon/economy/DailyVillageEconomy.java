package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** One in-game day: villagers consume stock, then work, earn and gain XP. */
public final class DailyVillageEconomy {
    private DailyVillageEconomy() {}

    public static void simulateDay(
            ServerLevel level,
            VillageEconomy economy,
            List<Villager> villagers,
            MarketCategory.BiomeMultipliers biome,
            int day
    ) {
        RandomSource random = level.random;

        // 1. Consume the village's combined needs, remembering how much of each was met
        Map<Item, Double> filled = new HashMap<>();
        VillageNeeds.dailyDemand(villagers).forEach((item, amount) -> {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
            int units = randomRound(amount, random);
            int stock = economy.getItemStock(id);
            int taken = Math.min(units, stock);
            if (taken > 0) {
                economy.removeItemStock(id, taken);
            }
            filled.put(item, units > 0 ? (double) taken / units : (stock > 0 ? 1.0 : 0.0));
        });

        double subsistence = EmeraldTycoonConfig.SUBSISTENCE_OUTPUT.get();
        int cap = EmeraldTycoonConfig.PRODUCTION_STOCK_CAP.get();

        // 2. Each working villager produces according to how well supplied they were
        for (Villager villager : villagers) {
            List<ProfessionTables.Entry> pool = ProfessionTables.producedBy(villager);
            if (pool.isEmpty()) {
                continue; // unemployed and nitwits only consume
            }
            double weight = 0.0;
            double met = 0.0;
            for (ProfessionTables.Entry need : ProfessionTables.consumedBy(villager)) {
                weight += need.amount();
                met += need.amount() * filled.getOrDefault(need.item(), 0.0);
            }
            double satisfaction = weight > 0.0 ? met / weight : 0.0;
            int levelBefore = villager.getVillagerData().getLevel();
            String made = null;
            long wage = 0L;

            // Even an unsupplied villager sometimes works, so a dead village can restart
            if (random.nextDouble() < subsistence + (1.0 - subsistence) * satisfaction) {
                ProfessionTables.Entry pick = chooseProduct(economy, villager, pool, random);
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(pick.item());
                float scarcity = biome.forCategory(PriceCatalog.resolve(pick.item()).category());
                double yield = pick.amount() * economy.getComfortMultiplier() / scarcity;
                int count = Math.min(randomRound(yield, random), Math.max(0, cap - economy.getItemStock(id)));
                if (count > 0) {
                    economy.addItemStock(id, count);
                    made = count + "x " + pick.item().getDescription().getString();
                }
            }

            if (satisfaction > 0.0) {
                int tier = villager.getVillagerData().getLevel();
                wage = Math.round(EmeraldTycoonConfig.DAILY_INCOME_PER_TIER.get() * tier * satisfaction);
                economy.addEmeraldFragments(wage);
                addXp(villager, randomRound(EmeraldTycoonConfig.DAILY_VILLAGER_XP.get() * satisfaction, random));
            }

            writeDiary(economy, villager, day, made, wage, filled, levelBefore);
        }
    }

    /** The villager's assigned item if it is still unlocked, otherwise a random pick like before. */
    private static ProfessionTables.Entry chooseProduct(
            VillageEconomy economy,
            Villager villager,
            List<ProfessionTables.Entry> pool,
            RandomSource random
    ) {
        ResourceLocation assigned = economy.getJobAssignment(villager.getUUID());
        if (assigned != null) {
            for (ProfessionTables.Entry entry : pool) {
                if (BuiltInRegistries.ITEM.getKey(entry.item()).equals(assigned)) {
                    return entry;
                }
            }
        }
        return pool.get(random.nextInt(pool.size()));
    }

    /** Up to three diary lines per working villager per day. {@code made} is null when nothing was produced. */
    private static void writeDiary(
            VillageEconomy economy,
            Villager villager,
            int day,
            String made,
            long wage,
            Map<Item, Double> filled,
            int levelBefore
    ) {
        UUID village = economy.getVillageId();
        UUID who = villager.getUUID();
        if (made != null) {
            VillagerLog.add(village, who, day, "Made " + made + (wage > 0L ? " and earned " + wage + "f." : "."));
        } else {
            VillagerLog.add(village, who, day, wage > 0L
                    ? "Had a slow day, but still earned " + wage + "f."
                    : "Had a slow day with nothing to show for it.");
        }
        List<String> lacking = new ArrayList<>();
        for (ProfessionTables.Entry need : ProfessionTables.consumedBy(villager)) {
            if (filled.getOrDefault(need.item(), 0.0) < 1.0 && lacking.size() < 3) {
                lacking.add(need.item().getDescription().getString());
            }
        }
        if (!lacking.isEmpty()) {
            VillagerLog.add(village, who, day, "Went without " + String.join(", ", lacking) + ".");
        }
        int levelAfter = villager.getVillagerData().getLevel();
        if (levelAfter > levelBefore) {
            VillagerLog.add(village, who, day, "Was promoted to level " + levelAfter + ".");
        }
    }

    /** Rounds up with a chance equal to the fraction, so 0.25 per day averages out correctly. */
    private static int randomRound(double value, RandomSource random) {
        int whole = (int) value;
        return whole + (random.nextDouble() < value - whole ? 1 : 0);
    }

    private static void addXp(Villager villager, int xp) {
        if (xp <= 0) {
            return;
        }
        villager.setVillagerXp(villager.getVillagerXp() + xp);
        int next = VillagerRoster.nextLevelXp(villager.getVillagerData().getLevel());
        if (next < 0 || villager.getVillagerXp() < next || villager.getTradingPlayer() != null) {
            return;
        }
        // Vanilla's own level-up also unlocks the new tier of trades; it is private
        try {
            Method levelUp = Villager.class.getDeclaredMethod("increaseMerchantCareer");
            levelUp.setAccessible(true);
            levelUp.invoke(villager);
        } catch (ReflectiveOperationException | RuntimeException e) {
            EmeraldTycoonMain.LOGGER.warn("Could not level up villager {}", villager.getUUID(), e);
        }
    }
}
