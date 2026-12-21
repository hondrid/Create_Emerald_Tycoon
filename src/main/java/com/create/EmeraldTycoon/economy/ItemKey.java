package com.create.EmeraldTycoon.economy;

import net.minecraft.world.item.ItemStack;

/** Map key for one exact item variant: the item plus all of its data. Count is ignored. */
public final class ItemKey {
    private final ItemStack stack;

    private ItemKey(ItemStack stack) {
        this.stack = stack;
    }

    public static ItemKey of(ItemStack stack) {
        return new ItemKey(stack.copyWithCount(1));
    }

    /** A fresh copy, so callers can never change the key itself. */
    public ItemStack toStack(int count) {
        return stack.copyWithCount(count);
    }

    @Override
    public boolean equals(Object other) {
        return this == other
                || (other instanceof ItemKey key && ItemStack.isSameItemSameComponents(stack, key.stack));
    }

    @Override
    public int hashCode() {
        return ItemStack.hashItemAndComponents(stack);
    }
}
