package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.TagParser;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BundleContents;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/** Everything about item data (enchantments, durability, names...) in the village stock. */
public final class ItemData {
    private static final int MAX_PRICED_ENCHANT_LEVELS = 20;
    private static final double MIN_DURABILITY_VALUE = 0.1;

    private ItemData() {}

    /** True when the stack is identical to a freshly made one, so it can be stored as a plain count. */
    public static boolean isPlain(ItemStack stack) {
        return stack.getComponentsPatch().isEmpty();
    }

    /**
     * Whether the village can take this stack without losing anything. Currency is not goods, and
     * filled containers stay out because their contents would not be priced.
     */
    public static boolean canStore(ItemStack stack, HolderLookup.Provider registries) {
        if (stack.isEmpty()
                || VillageNeeds.isCurrency(stack)
                || stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyItems().iterator().hasNext()
                || !stack.getOrDefault(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY).isEmpty()) {
            return false;
        }
        if (isPlain(stack)) {
            return true;
        }
        try {
            encode(stack, registries);
            return true;
        } catch (RuntimeException e) {
            return false; // another mod's data that can't be written: leave the item where it is
        }
    }

    /** SNBT form of a single item, as stored in the database. */
    public static String encode(ItemStack stack, HolderLookup.Provider registries) {
        return stack.copyWithCount(1).save(registries).toString();
    }

    /** Returns an empty stack when the text can no longer be read (e.g. a removed mod's enchantment). */
    public static ItemStack decode(String data, HolderLookup.Provider registries) {
        try {
            return ItemStack.parse(registries, TagParser.parseTag(data)).orElse(ItemStack.EMPTY);
        } catch (CommandSyntaxException e) {
            return ItemStack.EMPTY;
        }
    }

    /**
     * Price factor from the item's own data: wear lowers it, enchantments raise it.
     * A plain item is always 1.
     */
    public static double valueFactor(ItemStack stack) {
        double factor = 1.0;
        if (stack.isDamageableItem() && stack.getDamageValue() > 0) {
            double left = 1.0 - stack.getDamageValue() / (double) stack.getMaxDamage();
            factor *= Math.max(MIN_DURABILITY_VALUE, left);
        }
        int levels = enchantLevels(stack, DataComponents.ENCHANTMENTS)
                + enchantLevels(stack, DataComponents.STORED_ENCHANTMENTS); // enchanted books
        if (levels > 0) {
            factor *= 1.0 + Math.min(levels, MAX_PRICED_ENCHANT_LEVELS) * EmeraldTycoonConfig.ENCHANT_LEVEL_BONUS.get();
        }
        return factor;
    }

    private static int enchantLevels(ItemStack stack, DataComponentType<ItemEnchantments> type) {
        int levels = 0;
        for (var entry : stack.getOrDefault(type, ItemEnchantments.EMPTY).entrySet()) {
            if (!entry.getKey().is(EnchantmentTags.CURSE)) {
                levels += entry.getIntValue();
            }
        }
        return levels;
    }

    /** What an export filter remembers: the item and its data, but not wear or contents. */
    public static ItemStack filterGhost(ItemStack stack) {
        if (stack.isEmpty() || VillageNeeds.isCurrency(stack)) {
            return ItemStack.EMPTY;
        }
        ItemStack ghost = stack.copyWithCount(1);
        ignoreWear(ghost);
        if (ghost.has(DataComponents.CONTAINER)) ghost.set(DataComponents.CONTAINER, ItemContainerContents.EMPTY);
        if (ghost.has(DataComponents.BUNDLE_CONTENTS)) ghost.set(DataComponents.BUNDLE_CONTENTS, BundleContents.EMPTY);
        return ghost;
    }

    /** A plain filter takes any version of the item; a filter with data takes only matching data. */
    public static boolean matchesFilter(ItemStack goods, ItemStack filter) {
        if (!goods.is(filter.getItem())) {
            return false;
        }
        if (isPlain(filter)) {
            return true;
        }
        ItemStack comparable = goods.copyWithCount(1);
        ignoreWear(comparable);
        return ItemStack.isSameItemSameComponents(comparable, filter);
    }

    private static void ignoreWear(ItemStack stack) {
        if (stack.has(DataComponents.DAMAGE)) stack.set(DataComponents.DAMAGE, 0);
        if (stack.has(DataComponents.REPAIR_COST)) stack.set(DataComponents.REPAIR_COST, 0);
    }
}
