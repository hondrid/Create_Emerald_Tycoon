package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import javax.annotation.Nullable;

public enum EmeraldDenomination {
    FRAGMENT("Emerald Fragment", "emerald_fragment", 1L, Items.EMERALD),
    EMERALD("Emerald", "emerald", 9L, Items.EMERALD),
    EMERALD_BLOCK("Emerald Block", "emerald_block", 81L, Items.EMERALD_BLOCK),
    ENCHANTED_EMERALD_BLOCK("Enchanted Emerald Block", "enchanted_emerald_block", 162L, Items.EMERALD_BLOCK),
    COMPRESSED_EMERALD_BLOCK("Compressed Emerald Block", "compressed_emerald_block", 576L, Items.EMERALD_BLOCK),
    ECE_BLOCK("Enchanted Compressed Emerald Block", "ece_block", 1152L, Items.EMERALD_BLOCK);

    private final String displayName;
    private final String modItemPath;
    private final long fragmentsPerUnit;
    private final Item fallbackItem;

    EmeraldDenomination(String displayName, String modItemPath, long fragmentsPerUnit, Item fallbackItem) {
        this.displayName = displayName;
        this.modItemPath = modItemPath;
        this.fragmentsPerUnit = fragmentsPerUnit;
        this.fallbackItem = fallbackItem;
    }

    public String displayName() {
        return displayName;
    }

    public long fragmentsPerUnit() {
        return fragmentsPerUnit;
    }

    public Item resolveItem() {
        ResourceLocation customId = ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, modItemPath);
        if (BuiltInRegistries.ITEM.containsKey(customId)) {
            Item item = BuiltInRegistries.ITEM.get(customId);
            if (item != Items.AIR) {
                return item;
            }
        }
        return fallbackItem;
    }

    public boolean matchesStack(ItemStack stack) {
        if (stack.isEmpty()) return false;
        return stack.is(resolveItem());
    }

    public ItemStack createStack(int count) {
        int clamped = Math.max(1, Math.min(resolveItem().getDefaultMaxStackSize(), count));
        return new ItemStack(resolveItem(), clamped);
    }

    @Nullable
    public static EmeraldDenomination byOrdinal(int ordinal) {
        EmeraldDenomination[] values = values();
        if (ordinal < 0 || ordinal >= values.length) return null;
        return values[ordinal];
    }
}