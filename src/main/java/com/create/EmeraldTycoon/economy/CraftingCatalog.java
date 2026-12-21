package com.create.EmeraldTycoon.economy;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The crafting-grid recipes villagers can be asked to make. It runs on the server and on the client (which has
 * the same recipes), so the Requests tab can browse items and the server can price and carry out an order.
 *
 * Only plain shaped and shapeless recipes count. Special recipes (dyeing, fireworks, banners, ...), recipes whose
 * result or ingredients carry item data (potions, enchantments, names) and recipes that need their own result
 * are left out, because the village stock only holds plain items.
 *
 * When several recipes make the same item, only those that yield the same number per craft as the first one are
 * kept, so the fee (priced from that number) and the output always agree.
 */
public final class CraftingCatalog {
    private CraftingCatalog() {}

    /** One kind of ingredient: any of these items will do, and this many are needed per craft. */
    public record Req(List<ResourceLocation> options, int count) {}

    /** One way to make an item: resultCount of it per craft. */
    public record Recipe(int resultCount, List<Req> reqs) {}

    /** Every craftable item with its usable recipes, in recipe order. */
    public static Map<ResourceLocation, List<Recipe>> index(RecipeManager manager, HolderLookup.Provider access) {
        Map<ResourceLocation, List<Recipe>> out = new LinkedHashMap<>();
        for (RecipeHolder<CraftingRecipe> holder : manager.getAllRecipesFor(RecipeType.CRAFTING)) {
            ResourceLocation[] result = new ResourceLocation[1];
            Recipe recipe = convert(holder.value(), access, result);
            if (recipe != null) {
                out.computeIfAbsent(result[0], k -> new ArrayList<>()).add(recipe);
            }
        }
        out.replaceAll((id, recipes) -> sameCountAsFirst(recipes));
        return out;
    }

    /** Usable recipes for one item (see the class comment). */
    public static List<Recipe> recipesFor(RecipeManager manager, HolderLookup.Provider access, ResourceLocation item) {
        List<Recipe> out = new ArrayList<>();
        for (RecipeHolder<CraftingRecipe> holder : manager.getAllRecipesFor(RecipeType.CRAFTING)) {
            // Cheap check first: only convert recipes that make this item
            ItemStack result = holder.value().getResultItem(access);
            if (result.isEmpty() || !BuiltInRegistries.ITEM.getKey(result.getItem()).equals(item)) {
                continue;
            }
            ResourceLocation[] resultId = new ResourceLocation[1];
            Recipe recipe = convert(holder.value(), access, resultId);
            if (recipe != null) {
                out.add(recipe);
            }
        }
        return sameCountAsFirst(out);
    }

    private static List<Recipe> sameCountAsFirst(List<Recipe> recipes) {
        if (recipes.size() < 2) {
            return recipes;
        }
        int count = recipes.get(0).resultCount();
        List<Recipe> out = new ArrayList<>();
        for (Recipe recipe : recipes) {
            if (recipe.resultCount() == count) {
                out.add(recipe);
            }
        }
        return out;
    }

    @Nullable
    private static Recipe convert(CraftingRecipe recipe, HolderLookup.Provider access, ResourceLocation[] resultOut) {
        if (recipe.isSpecial()) {
            return null;
        }
        ItemStack out = recipe.getResultItem(access);
        if (out.isEmpty() || !out.getComponentsPatch().isEmpty()) {
            return null;
        }
        ResourceLocation resultId = BuiltInRegistries.ITEM.getKey(out.getItem());

        Map<String, Req> merged = new LinkedHashMap<>();
        for (Ingredient ingredient : recipe.getIngredients()) {
            ItemStack[] options = ingredient.getItems();
            if (options.length == 0) {
                continue;   // an empty slot in a shaped recipe
            }
            List<ResourceLocation> ids = new ArrayList<>();
            for (ItemStack option : options) {
                if (!option.getComponentsPatch().isEmpty()) {
                    return null;   // needs a specific potion, enchantment, ...
                }
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(option.getItem());
                if (!ids.contains(id)) {
                    ids.add(id);
                }
            }
            if (ids.contains(resultId)) {
                return null;
            }
            List<String> sorted = new ArrayList<>();
            ids.forEach(id -> sorted.add(id.toString()));
            sorted.sort(null);
            merged.merge(String.join(",", sorted), new Req(ids, 1), (a, b) -> new Req(a.options(), a.count() + 1));
        }
        if (merged.isEmpty()) {
            return null;
        }
        resultOut[0] = resultId;
        return new Recipe(out.getCount(), List.copyOf(merged.values()));
    }
}
