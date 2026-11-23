package com.create.EmeraldTycoon.economy;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;

import java.util.Map;

public final class MarketPricingEngine 
{
    // Dead-economy starting multiplier when stock is 0
    private static final float EMPTY_STOCK_DEMAND_MULT = 2.0f;
    // Minimum floor multiplier even under extreme oversupply
    private static final float OVERSUPPLY_FLOOR_MULT = 0.35f;
    // Export (buy from market) vs Input (sell to market) spread
    private static final float EXPORT_SPREAD = 1.15f;
    private static final float INPUT_SPREAD = 0.85f;

    private MarketPricingEngine() {}

    /**
     * Calculates the emerald fragment payout when inputting (selling) 1 unit of an item into the market.
     */
    public static long calculateInputPriceFragments(
            VillageEconomy economy,
            ItemStack stack,
            MarketCategory.BiomeMultipliers biomeMults,
            Map<VillagerProfession, Integer> census
    ) {
        MarketCategory category = MarketCategory.classify(stack);
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        int currentStock = economy.getItemStock(itemId);

        double unitValue = computeRawUnitValue(economy, category, currentStock, biomeMults, census);
        long fragments = Math.round(unitValue * INPUT_SPREAD);
        return Math.max(1L, fragments);
    }

    /**
     * Calculates the emerald fragment cost when exporting (buying) 1 unit of an item from the market.
     */
    public static long calculateExportPriceFragments(
            VillageEconomy economy,
            ItemStack stack,
            MarketCategory.BiomeMultipliers biomeMults,
            Map<VillagerProfession, Integer> census
    ) {
        MarketCategory category = MarketCategory.classify(stack);
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        int currentStock = economy.getItemStock(itemId);

        double unitValue = computeRawUnitValue(economy, category, currentStock, biomeMults, census);
        long fragments = Math.round(unitValue * EXPORT_SPREAD);
        return Math.max(1L, fragments);
    }

    private static double computeRawUnitValue(
            VillageEconomy economy,
            MarketCategory category,
            int currentStock,
            MarketCategory.BiomeMultipliers biomeMults,
            Map<VillagerProfession, Integer> census
    ) {
        long baseFragments = category.defaultBaseFragments();
        int villagers = Math.max(1, economy.getVillagerCount());

        // Target stock scales with village population
        int targetStock = switch (category) {
            case FOOD -> villagers * 32;
            case RESOURCES -> villagers * 48;
            case GOODS -> villagers * 24;
        };

        // High demand when stock is 0 (dead economy), tapering toward 1.0 at targetStock, and decaying on oversupply
        float stockRatio = (float) currentStock / (float) Math.max(1, targetStock);
        float scarcityMult;
        if (stockRatio <= 1.0f) {
            scarcityMult = Mth.lerp(stockRatio, EMPTY_STOCK_DEMAND_MULT, 1.0f);
        } else {
            float excess = Math.min(stockRatio - 1.0f, 3.0f) / 3.0f;
            scarcityMult = Mth.lerp(excess, 1.0f, OVERSUPPLY_FLOOR_MULT);
        }

        // Profession specialization lowers demand slightly for categories the village actively produces
        float professionMult = computeProfessionDemandModifier(category, census, villagers);

        // Biome scarcity multiplier + Comfort baseline multiplier
        float biomeMult = biomeMults.forCategory(category);
        float comfortMult = economy.getComfortMultiplier();

        return baseFragments * scarcityMult * professionMult * biomeMult * comfortMult;
    }

    private static float computeProfessionDemandModifier(
            MarketCategory category,
            Map<VillagerProfession, Integer> census,
            int totalVillagers
    ) {
        int relevantWorkers = 0;
        for (Map.Entry<VillagerProfession, Integer> entry : census.entrySet()) {
            VillagerProfession prof = entry.getKey();
            int count = entry.getValue();
            if (category == MarketCategory.FOOD &&
                    (prof == VillagerProfession.FARMER || prof == VillagerProfession.FISHERMAN || prof == VillagerProfession.BUTCHER)) {
                relevantWorkers += count;
            } else if (category == MarketCategory.RESOURCES &&
                    (prof == VillagerProfession.MASON || prof == VillagerProfession.TOOLSMITH || prof == VillagerProfession.WEAPONSMITH)) {
                relevantWorkers += count;
            } else if (category == MarketCategory.GOODS &&
                    (prof == VillagerProfession.LIBRARIAN || prof == VillagerProfession.CLERIC || prof == VillagerProfession.ARMORER || prof == VillagerProfession.LEATHERWORKER)) {
                relevantWorkers += count;
            }
        }
        float workerShare = (float) relevantWorkers / (float) Math.max(1, totalVillagers);
        // Up to 25% lower scarcity if the village has many workers producing this category
        return 1.0f - Mth.clamp(workerShare * 0.25f, 0.0f, 0.25f);
    }

    /**
     * Recomputes comfort multiplier based on total food units stored per villager.
     * Starving villages drop to 0.6x; well-fed villages rise up to 1.4x; extreme food glut tapers slightly.
     */
    public static float calculateComfortMultiplier(int totalFoodUnits, int villagerCount) {
        if (villagerCount <= 0) {
            return 0.75f; // Ghost town / unpopulated market
        }
        float foodPerVillager = (float) totalFoodUnits / (float) villagerCount;
        if (foodPerVillager < 8.0f) {
            // Underfed / dead economy
            return Mth.lerp(foodPerVillager / 8.0f, 0.60f, 1.00f);
        } else if (foodPerVillager <= 48.0f) {
            // Healthy surplus boosts comfort
            return Mth.lerp((foodPerVillager - 8.0f) / 40.0f, 1.00f, 1.40f);
        } else {
            // Oversupply saturation penalty gently pulls comfort back down toward 1.15
            float glut = Math.min((foodPerVillager - 48.0f) / 64.0f, 1.0f);
            return Mth.lerp(glut, 1.40f, 1.15f);
        }
    }
}