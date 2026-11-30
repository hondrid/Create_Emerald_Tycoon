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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class MarketPricingEngine {
    private MarketPricingEngine() {}

    private static final Map<ResourceLocation, Long> OVERRIDE_BASE_FRAGMENTS = new ConcurrentHashMap<>();
    
    private static final TagKey<Item> TAG_STORAGE_BLOCKS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "storage_blocks"));
    private static final TagKey<Item> TAG_INGOTS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "ingots"));
    private static final TagKey<Item> TAG_GEMS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "gems"));
    private static final TagKey<Item> TAG_RAW_MATERIALS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "raw_materials"));
    private static final TagKey<Item> TAG_ORES = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "ores"));
    private static final TagKey<Item> TAG_COBBLESTONES = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "cobblestones"));
    
    public static long computeProceduralBaseFragments(ItemStack stack, MarketCategory category) {
        ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        Long override = OVERRIDE_BASE_FRAGMENTS.get(itemId);
        if (override != null) {
            return override;
        }

        double base = category.defaultBaseFragments();

        // 1. Food component scaling (nutrition + saturation)
        FoodProperties food = stack.get(DataComponents.FOOD);
        if (food != null) {
            double foodScore = food.nutrition() * 3.0 + food.saturation() * 8.0;
            base = Math.max(6.0, foodScore);
        } else if (category == MarketCategory.FOOD) {
            base = Math.max(9.0, base * 0.75);
        }

        // 2. Common tag anchors for vanilla + modded materials
        if (stack.is(TAG_STORAGE_BLOCKS) || stack.is(Tags.Items.STORAGE_BLOCKS)) {
            base = Math.max(base, 144.0);
        } else if (stack.is(TAG_GEMS) || stack.is(Tags.Items.GEMS)) {
            base = Math.max(base, 81.0);
        } else if (stack.is(TAG_INGOTS) || stack.is(Tags.Items.INGOTS)) {
            base = Math.max(base, 36.0);
        } else if (stack.is(TAG_ORES) || stack.is(Tags.Items.ORES)) {
            base = Math.max(base, 27.0);
        } else if (stack.is(TAG_RAW_MATERIALS) || stack.is(Tags.Items.RAW_MATERIALS)) {
            base = Math.max(base, 24.0);
        } else if (stack.is(ItemTags.LOGS)) {
            base = Math.max(base, 12.0);
        } else if (stack.is(ItemTags.PLANKS)) {
            base = Math.max(base, 4.0);
        } else if (stack.is(TAG_COBBLESTONES) || stack.is(Tags.Items.COBBLESTONES)) {
            base = Math.max(base, 3.0);
        }

        // 3. Durability scaling for tools, weapons, and armor
        Integer maxDamage = stack.get(DataComponents.MAX_DAMAGE);
        if (maxDamage != null && maxDamage > 0) {
            double durabilityBonus = Math.sqrt(maxDamage) * 2.5;
            base = Math.max(base, 27.0) + durabilityBonus;
        }

        // 4. Stack-size anchor for items that stack to less than 64 (e.g., 16-stack items)
        int maxStack = stack.getMaxStackSize();
        if (maxStack > 1 && maxStack < 64) {
            base *= (64.0 / maxStack) * 0.65;
        }

        // 5. Rarity multiplier
        Rarity rarity = stack.getOrDefault(DataComponents.RARITY, Rarity.COMMON);
        base *= rarityMultiplier(rarity);

        return Math.max(1L, Math.round(base));
    }
    
    private static double rarityMultiplier(Rarity rarity) {
        return switch (rarity) {
            case COMMON -> 1.0;
            case UNCOMMON -> 1.35;
            case RARE -> 1.85;
            case EPIC -> 2.75;
        };
    }
    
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
        double spread = EmeraldTycoonConfig.INPUT_SPREAD.get();
        return Math.max(1L, Math.round(unitValue * spread));
    }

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
        double spread = EmeraldTycoonConfig.EXPORT_SPREAD.get();
        return Math.max(1L, Math.round(unitValue * spread));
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

        int targetStock = switch (category) {
            case FOOD -> villagers * 32;
            case RESOURCES -> villagers * 48;
            case GOODS -> villagers * 24;
        };

        float emptyDemandMult = EmeraldTycoonConfig.EMPTY_STOCK_DEMAND_MULTIPLIER.get().floatValue();
        float oversupplyFloorMult = EmeraldTycoonConfig.OVERSUPPLY_FLOOR_MULTIPLIER.get().floatValue();

        float stockRatio = (float) currentStock / (float) Math.max(1, targetStock);
        float scarcityMult;
        if (stockRatio <= 1.0f) {
            scarcityMult = Mth.lerp(stockRatio, emptyDemandMult, 1.0f);
        } else {
            float excess = Math.min(stockRatio - 1.0f, 3.0f) / 3.0f;
            scarcityMult = Mth.lerp(excess, 1.0f, oversupplyFloorMult);
        }

        float professionMult = computeProfessionDemandModifier(category, census, villagers);
        float biomeMult = biomeMults.forCategory(category);
        float comfortMult = economy.getComfortMultiplier();
        float moodMult = economy.getMoodState().priceMultiplier();

        return baseFragments * scarcityMult * professionMult * biomeMult * comfortMult * moodMult;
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

	public static float getDailyCategoryDemandMultiplier(VillageEconomy economy, MarketCategory food) 
	{
		// TODO Auto-generated method stub
		return 0;
	}
}