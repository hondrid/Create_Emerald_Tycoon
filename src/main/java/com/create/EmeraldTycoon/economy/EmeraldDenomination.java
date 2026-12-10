package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.registry.ModItems;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;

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

    public long getFragmentsPerUnit() {
        return fragmentsPerUnit;
    }
    
    public static long resolveFragmentValue(Item item)
    {
        EmeraldDenomination denomination = fromItem(item);
        return denomination != null ? denomination.getFragmentsPerUnit() : 0L;
    }
    
    public static EmeraldDenomination fromItem(Item item) 
    {
        if (item == null || item == Items.AIR) return null;
        for (EmeraldDenomination d : values()) {
            if (d.resolveItem() == item) {
                return d;
            }
        }
        return null;
    }

    public static boolean isDenomination(Item item) 
    {
        return fromItem(item) != null;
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
    
    public static java.util.List<EmeraldDenomination> descendingByValue() {
        java.util.List<EmeraldDenomination> list = new java.util.ArrayList<>(java.util.List.of(values()));
        list.sort((a, b) -> Long.compare(b.getFragmentsPerUnit(), a.getFragmentsPerUnit()));
        return list;
    }

    public static java.util.Map<EmeraldDenomination, Long> breakdownFragments(long totalFragments) {
        java.util.Map<EmeraldDenomination, Long> result = new java.util.LinkedHashMap<>();
        if (totalFragments <= 0L) return result;
        long remaining = totalFragments;
        for (EmeraldDenomination denom : descendingByValue()) {
            long unit = denom.getFragmentsPerUnit();
            if (unit > 0L && remaining >= unit) {
                long count = remaining / unit;
                result.put(denom, count);
                remaining %= unit;
            }
        }
        return result;
    }
}