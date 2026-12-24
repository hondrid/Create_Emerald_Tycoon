package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.registry.ModItemTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

/**
 * Health, meals and littering. What a villager ate and how hurt they were at the start of the day are kept
 * on the villager itself, so they survive restarts without a database change.
 */
public final class VillagerCare {
    private VillagerCare() {}

    private static final String MEAL_TIER = "EmeraldMealTier";
    private static final String HURT = "EmeraldHurt";
    private static final String LITTER = "EmeraldLitter";

    /** {@code best} is the finest food eaten, or null (and tier 0) when there was nothing. */
    public record Meal(int tier, int wanted, int eaten, @Nullable Item best) {}

    // ------------------------------------------------------------------ food

    /** 0 = not something villagers eat, otherwise 1 to 3. */
    public static int foodTier(Item item) {
        ItemStack stack = item.getDefaultInstance();
        if (!stack.has(DataComponents.FOOD) || stack.is(ModItemTags.VILLAGER_INEDIBLE)) {
            return 0;
        }
        if (stack.is(ModItemTags.FOOD_TIER_3)) {
            return 3;
        }
        return stack.is(ModItemTags.FOOD_TIER_2) ? 2 : 1;
    }

    /**
     * Takes today's meal out of the village stock, best tier first (the most plentiful food within a tier).
     * The meal is as large as the food amounts in common.json add up to, at least one item.
     */
    public static Meal serveMeal(VillageEconomy economy, Villager villager) {
        double amount = 0.0;
        for (ProfessionTables.Entry entry : ProfessionTables.upkeep(villager)) {
            if (foodTier(entry.item()) > 0) {
                amount += entry.amount();
            }
        }
        int wanted = (int) Math.max(1L, Math.round(amount));

        int eaten = 0;
        int bestTier = 0;
        Item best = null;
        while (eaten < wanted) {
            ResourceLocation pick = null;
            int pickTier = 0;
            int pickCount = 0;
            for (Map.Entry<ResourceLocation, Integer> stock : economy.getAllItemStock().entrySet()) {
                int tier = foodTier(BuiltInRegistries.ITEM.get(stock.getKey()));
                if (tier > pickTier || (tier > 0 && tier == pickTier && stock.getValue() > pickCount)) {
                    pick = stock.getKey();
                    pickTier = tier;
                    pickCount = stock.getValue();
                }
            }
            if (pick == null) {
                break;
            }
            economy.removeItemStock(pick, 1);
            eaten++;
            if (pickTier > bestTier) {
                bestTier = pickTier;
                best = BuiltInRegistries.ITEM.get(pick);
            }
        }
        villager.getPersistentData().putInt(MEAL_TIER, bestTier);
        return new Meal(bestTier, wanted, eaten, best);
    }

    /** Tier of the last meal, or -1 if this villager has not been through a day yet. */
    public static int lastMealTier(Villager villager) {
        return villager.getPersistentData().contains(MEAL_TIER) ? villager.getPersistentData().getInt(MEAL_TIER) : -1;
    }

    public static float mealBonus(int tier) {
        if (tier >= 3) {
            return EmeraldTycoonConfig.FOOD_TIER3_COMFORT.get().floatValue();
        }
        return tier == 2 ? EmeraldTycoonConfig.FOOD_TIER2_COMFORT.get().floatValue() : 0.0f;
    }

    // ------------------------------------------------------------------ health

    /** Share of health missing, 0 to 1. */
    public static float missingHealth(Villager villager) {
        return Mth.clamp(1.0f - villager.getHealth() / villager.getMaxHealth(), 0.0f, 1.0f);
    }

    public static void recordInjury(Villager villager) {
        villager.getPersistentData().putFloat(HURT, missingHealth(villager));
    }

    /**
     * Regeneration for a fed villager who is hurt; better food gives a higher level. Days being caught up on
     * heal the same amount at once, because effects would not stack.
     */
    public static void rejuvenate(Villager villager, int tier, boolean today) {
        int ticks = EmeraldTycoonConfig.REJUVENATION_SECONDS.get() * 20;
        if (tier <= 0 || ticks <= 0 || villager.getHealth() >= villager.getMaxHealth()) {
            return;
        }
        int amplifier = Math.min(tier, 3) - 1;
        if (today) {
            villager.addEffect(new MobEffectInstance(MobEffects.REGENERATION, ticks, amplifier));
        } else {
            villager.heal(ticks / (50 >> amplifier)); // Regeneration's own rate: 1 health per 50, 25 or 12 ticks
        }
    }

    /** The village's daily comfort loss from injuries and gain from good food, averaged over its villagers. */
    public static void updateVillageModifiers(VillageEconomy economy, List<Villager> villagers) {
        float hurt = 0.0f;
        float food = 0.0f;
        float joy = 0.0f;
        for (Villager villager : villagers) {
            hurt += villager.getPersistentData().getFloat(HURT);
            food += mealBonus(lastMealTier(villager));
            joy += VillagerWishes.comfortBonus(villager, VillagerWishes.today(villager.level()));
        }
        int count = Math.max(1, villagers.size());
        float weight = EmeraldTycoonConfig.HEALTH_COMFORT_PENALTY.get().floatValue();
        // Good food and villagers delighted by a granted wish both lift the village's comfort
        economy.setCareModifiers(hurt / count * weight, (food + joy) / count);
    }

    // ------------------------------------------------------------------ litter

    /** Called every {@code interval} ticks by the market; unhappy villagers now and then drop something. */
    public static void litter(ServerLevel level, BlockPos market, VillageEconomy economy, int interval) {
        double perDay = EmeraldTycoonConfig.LITTER_PER_DAY.get();
        if (perDay <= 0.0 || !level.isDay()) {
            return;
        }
        double chance = perDay * interval / 12000.0; // checks happen through the daytime half of the day
        RandomSource random = level.random;
        for (Villager villager : VillagerRoster.nearby(level, market)) {
            // Roll first: working out comfort is the expensive part
            if (random.nextDouble() >= chance || villager.isSleeping()) {
                continue;
            }
            if (VillagerProfiler.personalComfort(economy, villager)
                    >= EmeraldTycoonConfig.LITTER_COMFORT_THRESHOLD.get().floatValue()) {
                continue;
            }
            AABB area = new AABB(market).inflate(EmeraldTycoonConfig.CENSUS_RADIUS.get());
            int lying = level.getEntitiesOfClass(ItemEntity.class, area,
                    item -> item.getPersistentData().getBoolean(LITTER)).size();
            if (lying >= EmeraldTycoonConfig.LITTER_MAX_ITEMS.get()) {
                return;
            }
            BuiltInRegistries.ITEM.getTag(ModItemTags.VILLAGER_LITTER)
                    .flatMap(tag -> tag.getRandomElement(random))
                    .map(Holder::value)
                    .ifPresent(item -> drop(level, villager, new ItemStack(item, 1 + random.nextInt(2))));
        }
    }

    private static void drop(ServerLevel level, Villager villager, ItemStack stack) {
        ItemEntity entity = new ItemEntity(level, villager.getX(), villager.getY() + 0.5, villager.getZ(), stack);
        entity.getPersistentData().putBoolean(LITTER, true);
        entity.setDefaultPickUpDelay();
        level.addFreshEntity(entity);
    }
}
