package com.create.EmeraldTycoon.economy;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.trading.MerchantOffer;

import java.util.HashMap;
import java.util.Map;

/**
 * Works out what a village WANTS, as a target stock per item. Anything the village holds below its target
 * shows up on the Wanted tab and earns a shortage premium (see MarketPricingEngine).
 *
 * Demand comes from the live villagers around the market:
 *   1. Direct: every item a villager's trades consume (their cost A / cost B), a few trades' worth of each.
 *   2. Indirect (recipe cost): the ingredients of every item a villager sells, a couple of crafts' worth.
 *
 * Currency is never "wanted". Everything not listed here is still accepted at the market, just without a
 * premium and at the unwanted-item multiplier.
 */
public final class VillageNeeds {
    private VillageNeeds() {}

    private static final int TRADE_BUFFER = 4;        // keep ~4 trades' worth of each trade input
    private static final int INGREDIENT_BUFFER = 2;   // keep ~2 crafts' worth of ingredients for sold goods
    private static final int MAX_TARGET = 512;
    private static final long REFRESH_TICKS = 400L;   // recompute at most every 20 s per village

    /** result item -> (ingredient item -> count per craft). Built lazily, cleared when tags/recipes reload. */
    private static volatile Map<Item, Map<Item, Integer>> recipeIngredients = null;

    public static void clearCache() {
        recipeIngredients = null;
    }

    /** Recomputes the village's needs if they're older than REFRESH_TICKS. Cheap to call often. */
    public static void refreshIfStale(ServerLevel level, BlockPos market, VillageEconomy economy) {
        long now = level.getGameTime();
        if (economy.getNeedsTick() >= 0L && now - economy.getNeedsTick() < REFRESH_TICKS) {
            return;
        }
        economy.setNeeds(compute(level, market), now);
    }

    public static boolean isCurrency(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        return EmeraldDenomination.isDenomination(stack.getItem());
    }

    private static Map<ResourceLocation, Integer> compute(ServerLevel level, BlockPos market) {
        Map<Item, Map<Item, Integer>> recipes = ingredientIndex(level);
        Map<ResourceLocation, Integer> targets = new HashMap<>();

        for (Villager villager : VillagerRoster.nearby(level, market)) {
            for (MerchantOffer offer : villager.getOffers()) {
                addTarget(targets, offer.getCostA(), TRADE_BUFFER);
                addTarget(targets, offer.getCostB(), TRADE_BUFFER);

                Map<Item, Integer> parts = recipes.get(offer.getResult().getItem());
                if (parts != null) {
                    for (Map.Entry<Item, Integer> part : parts.entrySet()) {
                        addTarget(targets, new ItemStack(part.getKey()), part.getValue() * INGREDIENT_BUFFER);
                    }
                }
            }
        }

        targets.replaceAll((id, amount) -> Math.min(amount, MAX_TARGET));
        return targets;
    }

    /** Adds stack.getCount() * multiplier to the item's target, ignoring empty stacks and currency. */
    private static void addTarget(Map<ResourceLocation, Integer> targets, ItemStack stack, int multiplier) {
        if (stack.isEmpty() || isCurrency(stack)) {
            return;
        }
        int amount = Math.max(1, stack.getCount()) * multiplier;
        targets.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()), amount, Integer::sum);
    }

    private static Map<Item, Map<Item, Integer>> ingredientIndex(ServerLevel level) {
        Map<Item, Map<Item, Integer>> index = recipeIngredients;
        if (index != null) {
            return index;
        }

        index = new HashMap<>();
        HolderLookup.Provider access = level.registryAccess();
        for (RecipeHolder<CraftingRecipe> holder : level.getRecipeManager().getAllRecipesFor(RecipeType.CRAFTING)) {
            CraftingRecipe recipe = holder.value();
            ItemStack out = recipe.getResultItem(access);
            if (out.isEmpty() || index.containsKey(out.getItem())) {
                continue;   // first recipe for an item wins
            }
            // Skip "decompression" recipes (1 block -> 9 ingots): ingots really come from ore, not blocks
            if (recipe.getIngredients().size() == 1 && out.getCount() > 1) {
                continue;
            }

            Map<Item, Integer> parts = new HashMap<>();
            for (Ingredient ingredient : recipe.getIngredients()) {
                ItemStack[] options = ingredient.getItems();
                if (options.length == 0) {
                    continue;
                }
                Item pick = options[0].getItem();
                if (pick != out.getItem()) {
                    parts.merge(pick, 1, Integer::sum);
                }
            }
            if (!parts.isEmpty()) {
                index.put(out.getItem(), parts);
            }
        }

        recipeIngredients = index;
        return index;
    }
}
