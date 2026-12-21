package com.create.EmeraldTycoon.block.entity;

import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * What funnels, chutes, hoppers and pipes see on an Import or Export block: the coin slots followed
 * by the goods slots.
 * <ul>
 *   <li>Import: goods go in only; coins can go in or out.</li>
 *   <li>Export: goods come out only; coins go in only, so a funnel can't drain the payment.</li>
 * </ul>
 */
public final class AutomationItemHandler implements IItemHandler {
    private final IItemHandler coins;
    private final IItemHandler goods;
    private final boolean export;

    private AutomationItemHandler(IItemHandler coins, IItemHandler goods, boolean export) {
        this.coins = coins;
        this.goods = goods;
        this.export = export;
    }

    public static AutomationItemHandler forImport(IItemHandler coins, IItemHandler goods) {
        return new AutomationItemHandler(coins, goods, false);
    }

    public static AutomationItemHandler forExport(IItemHandler coins, IItemHandler goods) {
        return new AutomationItemHandler(coins, goods, true);
    }

    private boolean isCoinSlot(int slot) {
        return slot < coins.getSlots();
    }

    @Override
    public int getSlots() {
        return coins.getSlots() + goods.getSlots();
    }

    @Override
    public ItemStack getStackInSlot(int slot) {
        return isCoinSlot(slot) ? coins.getStackInSlot(slot) : goods.getStackInSlot(slot - coins.getSlots());
    }

    @Override
    public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
        if (isCoinSlot(slot)) return coins.insertItem(slot, stack, simulate);
        return export ? stack : goods.insertItem(slot - coins.getSlots(), stack, simulate);
    }

    @Override
    public ItemStack extractItem(int slot, int amount, boolean simulate) {
        if (isCoinSlot(slot)) return export ? ItemStack.EMPTY : coins.extractItem(slot, amount, simulate);
        return export ? goods.extractItem(slot - coins.getSlots(), amount, simulate) : ItemStack.EMPTY;
    }

    @Override
    public int getSlotLimit(int slot) {
        return isCoinSlot(slot) ? coins.getSlotLimit(slot) : goods.getSlotLimit(slot - coins.getSlots());
    }

    @Override
    public boolean isItemValid(int slot, ItemStack stack) {
        if (isCoinSlot(slot)) return coins.isItemValid(slot, stack);
        return !export && goods.isItemValid(slot - coins.getSlots(), stack);
    }
}
