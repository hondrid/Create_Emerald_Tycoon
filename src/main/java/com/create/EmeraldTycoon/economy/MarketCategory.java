package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.biome.Biome;
import net.neoforged.neoforge.common.Tags;

public enum MarketCategory {
    FOOD(TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "market_food")), 18L),
    RESOURCES(TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "market_resources")), 27L),
    GOODS(TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "market_goods")), 45L);

    private final TagKey<Item> tag;
    private final long defaultBaseFragments;

    MarketCategory(TagKey<Item> tag, long defaultBaseFragments) {
        this.tag = tag;
        this.defaultBaseFragments = defaultBaseFragments;
    }

    public TagKey<Item> tag() {
        return tag;
    }

    public long defaultBaseFragments() {
        return defaultBaseFragments;
    }

    public static MarketCategory classify(ItemStack stack) {
        if (stack.is(FOOD.tag) || stack.has(DataComponents.FOOD)) {
            return FOOD;
        }
        if (stack.is(RESOURCES.tag)) {
            return RESOURCES;
        }
        return GOODS;
    }

    /**
     * Biome multipliers affect supply/demand pressure:
     * Low production in a biome raises local scarcity (higher demand multiplier).
     * High production in a biome lowers local scarcity (cheaper/abundant).
     */
    public record BiomeMultipliers(float foodScarcity, float resourceScarcity, float goodsScarcity) {
        public static BiomeMultipliers fromBiome(Holder<Biome> biome) {
            // Desert / Badlands: low food, low resource, medium goods
            if (biome.is(BiomeTags.IS_BADLANDS) || biome.is(Tags.Biomes.IS_DESERT)) {
                return new BiomeMultipliers(1.45f, 1.40f, 1.00f);
            }
            // Mountains / Hills: medium food, high resource (abundant ore/stone -> low scarcity), low goods
            if (biome.is(BiomeTags.IS_MOUNTAIN) || biome.is(BiomeTags.IS_HILL)) {
                return new BiomeMultipliers(1.05f, 0.70f, 1.35f);
            }
            // Plains / Meadow / Savanna: high food (low food scarcity), medium resource, medium goods
            if (biome.is(Tags.Biomes.IS_PLAINS)) {
                return new BiomeMultipliers(0.75f, 1.05f, 1.00f);
            }
            // Forest / Taiga / Jungle: medium food, high wood/resource, medium goods
            if (biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_TAIGA) || biome.is(BiomeTags.IS_JUNGLE)) {
                return new BiomeMultipliers(0.95f, 0.80f, 1.05f);
            }
            // Default temperate/unclassified
            return new BiomeMultipliers(1.00f, 1.00f, 1.00f);
        }

        public float forCategory(MarketCategory category) {
            return switch (category) {
                case FOOD -> foodScarcity;
                case RESOURCES -> resourceScarcity;
                case GOODS -> goodsScarcity;
            };
        }
    }
}