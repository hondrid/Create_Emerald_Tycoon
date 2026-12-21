package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Works out what a village WANTS, as a target stock per item. Anything below its target earns a shortage
 * premium (see MarketPricingEngine).
 *
 * target = (sum of each villager's expected daily needs, see JobPlanner)
 *          x stockBufferDays x biome scarcity of the item's category
 *
 * Idle villagers only count their food; villagers with a job also count that job's supplies and inputs.
 */
public final class VillageNeeds {
    private VillageNeeds() {}

    private static final int MAX_TARGET = 512;
    private static final long REFRESH_TICKS = 400L;   // recompute at most every 20 s per village

    /** Recomputes the village's needs if they're older than REFRESH_TICKS. Cheap to call often. */
    public static void refreshIfStale(ServerLevel level, BlockPos market, VillageEconomy economy) {
        long now = level.getGameTime();
        if (economy.getNeedsTick() >= 0L && now - economy.getNeedsTick() < REFRESH_TICKS) {
            return;
        }
        economy.setNeeds(compute(level, market, economy), now);
    }

    public static boolean isCurrency(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        return EmeraldDenomination.isDenomination(stack.getItem());
    }

    /** Units of each item these villagers are expected to use up per day, given what each one is doing. */
    public static Map<Item, Double> dailyDemand(List<Villager> villagers, VillageEconomy economy) {
        Map<Item, Double> demand = new HashMap<>();
        for (Villager villager : villagers) {
            for (ProfessionTables.Entry entry : JobPlanner.expectedNeeds(economy, villager)) {
                demand.merge(entry.item(), entry.amount(), Double::sum);
            }
        }
        return demand;
    }

    private static Map<ResourceLocation, Integer> compute(ServerLevel level, BlockPos market, VillageEconomy economy) {
        MarketCategory.BiomeMultipliers biome = BiomePriceManager.resolve(level.getBiome(market));
        int days = EmeraldTycoonConfig.STOCK_BUFFER_DAYS.get();
        Map<ResourceLocation, Integer> targets = new HashMap<>();

        dailyDemand(VillagerRoster.nearby(level, market), economy).forEach((item, perDay) -> {
            float scarcity = biome.forCategory(PriceCatalog.resolve(item).category());
            int target = (int) Math.ceil(perDay * days * scarcity);
            if (target > 0) {
                targets.put(BuiltInRegistries.ITEM.getKey(item), Math.min(target, MAX_TARGET));
            }
        });
        return targets;
    }
}
