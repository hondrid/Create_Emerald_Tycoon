package com.create.EmeraldTycoon.registry;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;

public final class ModItemTags 
{
    public static final TagKey<Item> MARKET_FOOD = create("market_food");
    public static final TagKey<Item> MARKET_RESOURCES = create("market_resources");
    public static final TagKey<Item> MARKET_GOODS = create("market_goods");

    /** Foods villagers eat. Anything edible that is in no tier tag counts as tier 1. */
    public static final TagKey<Item> FOOD_TIER_2 = create("food_tier_2");
    public static final TagKey<Item> FOOD_TIER_3 = create("food_tier_3");
    /** Edible items villagers leave alone. */
    public static final TagKey<Item> VILLAGER_INEDIBLE = create("villager_inedible");
    public static final TagKey<Item> VILLAGER_LITTER = create("villager_litter");

    private ModItemTags() {}

    private static TagKey<Item> create(String path) {
        return TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, path));
    }
}