package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.project.BuilderJobs;
import net.minecraft.Util;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * One in-game day: every villager picks today's job, the village's stock covers what those jobs use up,
 * then working villagers produce, earn and gain XP.
 */
public final class DailyVillageEconomy {
    private DailyVillageEconomy() {}

    public static void simulateDay(
            ServerLevel level,
            VillageEconomy economy,
            List<Villager> villagers,
            MarketCategory.BiomeMultipliers biome,
            int day,
            boolean today
    ) {
        RandomSource random = level.random;

        // 0. Decide today's job for everyone. Supplies and inputs are only needed when working
        Map<Villager, JobPlanner.Plan> plans = new LinkedHashMap<>();
        Map<Villager, List<ProfessionTables.Entry>> needsOf = new HashMap<>();
        Map<Item, Double> demand = new HashMap<>();
        for (Villager villager : villagers) {
            JobPlanner.Plan plan = JobPlanner.plan(economy, villager, random);
            List<ProfessionTables.Entry> needs = JobPlanner.needsBesidesMeals(villager, plan);
            plans.put(villager, plan);
            needsOf.put(villager, needs);
            for (ProfessionTables.Entry need : needs) {
                demand.merge(need.item(), need.amount(), Double::sum);
            }
        }

        // 1. Consume the village's combined needs, remembering how much of each was met
        Map<Item, Double> filled = new HashMap<>();
        demand.forEach((item, amount) -> {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
            int units = randomRound(amount, random);
            int stock = economy.getItemStock(id);
            int taken = Math.min(units, stock);
            if (taken > 0) {
                economy.removeItemStock(id, taken);
            }
            filled.put(item, units > 0 ? (double) taken / units : (stock > 0 ? 1.0 : 0.0));
        });

        // 1b. Meals, after job inputs so nobody eats what a butcher was about to cook. Wounds are noted first,
        // then the worst hurt eat first and so get the best food
        List<Villager> diners = new ArrayList<>(villagers);
        Util.shuffle(diners, random);
        diners.sort(Comparator.comparingDouble((Villager v) -> VillagerCare.missingHealth(v)).reversed());
        Map<Villager, VillagerCare.Meal> meals = new HashMap<>();
        for (Villager villager : diners) {
            VillagerCare.recordInjury(villager);
            VillagerCare.Meal meal = VillagerCare.serveMeal(economy, villager);
            meals.put(villager, meal);
            VillagerCare.rejuvenate(villager, meal.tier(), today);
        }

        double subsistence = EmeraldTycoonConfig.SUBSISTENCE_OUTPUT.get();
        int cap = EmeraldTycoonConfig.PRODUCTION_STOCK_CAP.get();

        // 2. Each working villager produces according to how well supplied they were
        for (Villager villager : villagers) {
            VillagerCare.Meal meal = meals.get(villager);
            if (ProfessionTables.producedBy(villager).isEmpty()) {
                continue; // unemployed and nitwits only consume
            }
            JobPlanner.Plan plan = plans.get(villager);
            List<ProfessionTables.Entry> needs = needsOf.get(villager);
            double weight = meal.wanted();
            double met = meal.eaten();
            for (ProfessionTables.Entry need : needs) {
                weight += need.amount();
                met += need.amount() * filled.getOrDefault(need.item(), 0.0);
            }
            double satisfaction = weight > 0.0 ? met / weight : 1.0;
            int levelBefore = villager.getVillagerData().getLevel();

            if (plan.idle()) {
                // Resting: no output, wages or XP, and only the every-day needs were used
                writeDiary(economy, villager, day, plan, null, 0L, needs, filled, meal, levelBefore);
                continue;
            }

            String made = null;
            long wage = 0L;

            // Even an unsupplied villager sometimes works, so a dead village can restart
            if (random.nextDouble() < subsistence + (1.0 - subsistence) * satisfaction) {
                ProfessionTables.Entry pick = plan.product();
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(pick.item());
                // The level they started the day at: a promotion earned today applies from tomorrow
                double yield = ProductionYield.of(pick, levelBefore, biome, economy.getComfortMultiplier()).total();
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

            writeDiary(economy, villager, day, plan, made, wage, needs, filled, meal, levelBefore);
        }

        // 3. Special orders from players: villagers work on them on top of their normal job
        SpecialOrders.processDay(level, economy, villagers.stream()
                .filter(v -> !BuilderJobs.isBuilder(economy.getJobAssignment(v.getUUID())))
                .toList(), day);

        // 4. Wishes: villagers ask for things their profession values (only on the real current day)
        if (today) {
            VillagerWishes.processDay(level, economy, villagers, day);
        }
    }

    /** Up to four diary lines per working villager per day. {@code made} is null when nothing was produced. */
    private static void writeDiary(
            VillageEconomy economy,
            Villager villager,
            int day,
            JobPlanner.Plan plan,
            String made,
            long wage,
            List<ProfessionTables.Entry> needs,
            Map<Item, Double> filled,
            VillagerCare.Meal meal,
            int levelBefore
    ) {
        UUID village = economy.getVillageId();
        UUID who = villager.getUUID();
        if (plan.idle()) {
            VillagerLog.add(village, who, day, BuilderJobs.isBuilder(economy.getJobAssignment(who))
                    ? "Spent the day on a village project." : "Rested for the day.");
        } else if (made != null) {
            VillagerLog.add(village, who, day, "Made " + made + (wage > 0L ? " and earned " + wage + "f." : "."));
        } else {
            VillagerLog.add(village, who, day, wage > 0L
                    ? "Had a slow day, but still earned " + wage + "f."
                    : "Had a slow day with nothing to show for it.");
        }
        if (meal.best() != null) {
            VillagerLog.add(village, who, day, "Ate " + meal.best().getDescription().getString() + ".");
        }
        List<String> lacking = new ArrayList<>();
        if (meal.eaten() < meal.wanted()) {
            lacking.add("food");
        }
        for (ProfessionTables.Entry need : needs) {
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
