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

    private ModItemTags() {}

    private static TagKey<Item> create(String path) {
        return TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, path));
    }
}