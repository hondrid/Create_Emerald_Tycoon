package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.neoforged.neoforge.common.Tags;

import javax.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class MarketPricingEngine {
    private MarketPricingEngine() {}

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
        return 1.0f - Mth.clamp(workerShare * 0.25f, 0.0f, 0.25f);
    }

    /**
     * Combines stored food per villager, bed-to-villager housing coverage, and total stock volume
     * (including slight oversupply drag when total stock is huge) into a baseline comfort multiplier.
     */
    public static float calculateComfortMultiplier(
            int totalFoodUnits,
            int totalStockUnits,
            int villagerCount,
            int bedCount
    ) {
        if (villagerCount <= 0) {
            return 0.75f;
        }

        // 1. Food comfort component
        float foodPerVillager = (float) totalFoodUnits / (float) villagerCount;
        float foodComfort;
        if (foodPerVillager < 8.0f) {
            foodComfort = Mth.lerp(foodPerVillager / 8.0f, 0.60f, 1.00f);
        } else if (foodPerVillager <= 48.0f) {
            foodComfort = Mth.lerp((foodPerVillager - 8.0f) / 40.0f, 1.00f, 1.35f);
        } else {
            float glut = Math.min((foodPerVillager - 48.0f) / 64.0f, 1.0f);
            foodComfort = Mth.lerp(glut, 1.35f, 1.15f);
        }

        // 2. Bed / shelter ratio component
        float bedRatio = (float) bedCount / (float) villagerCount;
        float bedComfort;
        if (bedRatio < 1.0f) {
            // Overcrowded / homeless villagers penalize comfort
            bedComfort = Mth.lerp(bedRatio, 0.75f, 1.00f);
        } else {
            // Extra spare beds slightly boost comfort up to +10%
            float spare = Math.min((bedRatio - 1.0f) / 1.0f, 1.0f);
            bedComfort = Mth.lerp(spare, 1.00f, 1.10f);
        }

        // 3. Mild oversupply effect when total stock far exceeds baseline needs
        float expectedBaselineStock = villagerCount * 96.0f;
        float stockRatio = totalStockUnits / Math.max(1.0f, expectedBaselineStock);
        float oversupplyFactor = 1.0f;
        if (stockRatio > 2.5f) {
            float over = Math.min((stockRatio - 2.5f) / 5.0f, 1.0f);
            oversupplyFactor = Mth.lerp(over, 1.0f, 0.85f);
        }

        return Mth.clamp(foodComfort * bedComfort * oversupplyFactor, 0.50f, 1.60f);
    }

    public static VillageEconomy.MoodState determineMoodState(
            float comfortMultiplier,
            int villagerCount,
            int bedCount,
            long seed
    ) {
        if (villagerCount <= 0) {
            return VillageEconomy.MoodState.NORMAL;
        }

        boolean severeHousingShortage = bedCount < (villagerCount / 2);

        // Violent riot when comfort is very low or severe overcrowding combines with low comfort
        if (comfortMultiplier < 0.72f || (severeHousingShortage && comfortMultiplier < 0.85f)) {
            return VillageEconomy.MoodState.VIOLENT_RIOT;
        }

        // Protesting riot when comfort dips below baseline
        if (comfortMultiplier < 0.90f) {
            return VillageEconomy.MoodState.PROTESTING_RIOT;
        }

        // Festival when comfort is high and housing is at least meeting population
        if (comfortMultiplier >= 1.20f && bedCount >= villagerCount) {
            // Deterministic daily check so lazy updates on the same day agree
            long mix = seed ^ (seed >>> 30);
            mix *= 0xbf58476d1ce4e5b9L;
            mix = (mix ^ (mix >>> 27)) * 0x94d049bb133111ebL;
            double roll = ((mix ^ (mix >>> 31)) >>> 11) / (double) (1L << 53);
            if (roll < 0.35) {
                return VillageEconomy.MoodState.FESTIVAL;
            }
        }

        return VillageEconomy.MoodState.NORMAL;
    }

    public static long calculateInputPriceFragments(
            VillageEconomy economy,
            ItemStack stack,
            MarketCategory.BiomeMultipliers biomeMults,
            Map<VillagerProfession, Integer> census
    ) {
        return calculateInputTotalFragments(economy, stack, 1, biomeMults, census);
    }

    /** What the village pays for {@code qty} units, each priced at the stock it is added to. */
    public static long calculateInputTotalFragments(
            VillageEconomy economy,
            ItemStack stack,
            int qty,
            MarketCategory.BiomeMultipliers biomeMults,
            Map<VillagerProfession, Integer> census
    ) {
        PriceCatalog.PriceEntry entry = PriceCatalog.resolve(stack);
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        int stock = economy.getItemStock(id);
        long total = 0L;
        for (int i = 0; i < qty; i++) {
            double unitValue = computeRawUnitValue(economy, entry, id, stock + i, biomeMults, census, false);
            long unitPay = Math.max(0L, Math.round(unitValue * EmeraldTycoonConfig.INPUT_SPREAD.get()));
            if (unitPay == 0L) {
                // Once saturated to 0, all subsequent units in the same batch are also 0
                break;
            }
            total += unitPay;
        }
        return total;
    }

    public static long calculateExportPriceFragments(
            VillageEconomy economy,
            ItemStack stack,
            MarketCategory.BiomeMultipliers biomeMults,
            Map<VillagerProfession, Integer> census
    ) {
        return calculateExportTotalFragments(economy, stack, 1, biomeMults, census);
    }

    /** Cost of {@code qty} units, each priced at the stock left behind, so selling straight back never profits. */
    public static long calculateExportTotalFragments(
            VillageEconomy economy,
            ItemStack stack,
            int qty,
            MarketCategory.BiomeMultipliers biomeMults,
            Map<VillagerProfession, Integer> census
    ) {
        PriceCatalog.PriceEntry entry = PriceCatalog.resolve(stack);
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        int stock = economy.getItemStock(id);
        long total = 0L;
        for (int i = 0; i < qty; i++) {
            double unitValue = computeRawUnitValue(economy, entry, id, Math.max(0, stock - i - 1), biomeMults, census, true);
            total += Math.max(1L, Math.round(unitValue * EmeraldTycoonConfig.EXPORT_SPREAD.get()));
        }
        return total;
    }

    private static double computeRawUnitValue(
            VillageEconomy economy,
            PriceCatalog.PriceEntry entry,
            ResourceLocation itemId,
            int currentStock,
            MarketCategory.BiomeMultipliers biomeMults,
            Map<VillagerProfession, Integer> census,
            boolean forExport
    ) {
        MarketCategory category = entry.category();
        long baseFragments = entry.base();
        int villagers = Math.max(1, economy.getVillagerCount());

        int need = economy.getNeedTarget(itemId);
        boolean wanted = need > 0;
        int targetStock = wanted ? need : Math.max(4, villagers * 2);

        float emptyDemandMult = EmeraldTycoonConfig.EMPTY_STOCK_DEMAND_MULTIPLIER.get().floatValue();
        float oversupplyFloorMult = EmeraldTycoonConfig.OVERSUPPLY_FLOOR_MULTIPLIER.get().floatValue();

        float stockRatio = (float) currentStock / (float) Math.max(1, targetStock);
        float scarcityMult;
        if (stockRatio <= 1.0f) {
            // Only wanted items earn a shortage premium when below target
            scarcityMult = Mth.lerp(stockRatio, wanted ? emptyDemandMult : 1.0f, 1.0f);
        } else if (forExport || stockRatio <= 4.0f) {
            // Between 1x and 4x target stock, decay toward oversupplyFloorMult
            float excess = Math.min(stockRatio - 1.0f, 3.0f) / 3.0f;
            scarcityMult = Mth.lerp(excess, 1.0f, oversupplyFloorMult);
        } else {
            // Past 4x target stock on player sales (input), saturate down to 0.0 at 8x target stock
            float saturation = Math.min(stockRatio - 4.0f, 4.0f) / 4.0f;
            scarcityMult = Mth.lerp(saturation, oversupplyFloorMult, 0.0f);
        }

        double raw = baseFragments * scarcityMult
                * getDailyCategoryDemandMultiplier(economy, category, census, biomeMults);
        if (!wanted) {
            raw *= EmeraldTycoonConfig.UNWANTED_ITEM_MULTIPLIER.get();
        }
        if (!forExport && scarcityMult <= 0.0f) {
            return 0.0;
        }
        double clamped = entry.clamp(raw);
        if (!forExport) {
            // Allow entry.clamp's upper cap while permitting buyback price to decay below its min floor to 0
            return Math.min(raw, clamped);
        }
        return clamped;
    }
    
    /** Village-wide price factor for a category: professions, biome, comfort and mood. */
    public static float getDailyCategoryDemandMultiplier(
            VillageEconomy economy,
            MarketCategory category,
            Map<VillagerProfession, Integer> census,
            @Nullable MarketCategory.BiomeMultipliers biomeMults
    ) {
        int villagers = Math.max(1, economy.getVillagerCount());
        float biomeMult = biomeMults != null ? biomeMults.forCategory(category) : 1.0f;
        return computeProfessionDemandModifier(category, census, villagers)
                * biomeMult
                * economy.getComfortMultiplier()
                * economy.getMoodState().priceMultiplier();
    }
}