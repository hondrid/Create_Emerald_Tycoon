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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** One in-game day: villagers consume stock, then work, earn and gain XP. */
public final class DailyVillageEconomy {
    private DailyVillageEconomy() {}

    public static void simulateDay(
            ServerLevel level,
            VillageEconomy economy,
            List<Villager> villagers,
            MarketCategory.BiomeMultipliers biome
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

            // Even an unsupplied villager sometimes works, so a dead village can restart
            if (random.nextDouble() < subsistence + (1.0 - subsistence) * satisfaction) {
                ProfessionTables.Entry pick = pool.get(random.nextInt(pool.size()));
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(pick.item());
                float scarcity = biome.forCategory(PriceCatalog.resolve(pick.item()).category());
                double yield = pick.amount() * economy.getComfortMultiplier() / scarcity;
                int count = Math.min(randomRound(yield, random), Math.max(0, cap - economy.getItemStock(id)));
                if (count > 0) {
                    economy.addItemStock(id, count);
                }
            }

            if (satisfaction > 0.0) {
                int tier = villager.getVillagerData().getLevel();
                economy.addEmeraldFragments(Math.round(
                        EmeraldTycoonConfig.DAILY_INCOME_PER_TIER.get() * tier * satisfaction));
                addXp(villager, randomRound(EmeraldTycoonConfig.DAILY_VILLAGER_XP.get() * satisfaction, random));
            }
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
