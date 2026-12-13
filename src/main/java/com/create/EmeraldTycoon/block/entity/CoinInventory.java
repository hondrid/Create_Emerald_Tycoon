package com.create.EmeraldTycoon.block.entity;

import com.create.EmeraldTycoon.economy.EmeraldDenomination;
import com.create.EmeraldTycoon.economy.VillageNeeds;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.ItemStackHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Currency-only inventory that keeps its contents in the highest denominations possible. */
public class CoinInventory extends ItemStackHandler {
    public static final int SLOTS = 9;
    private final Runnable onChange;

    public CoinInventory(Runnable onChange) {
        super(SLOTS);
        this.onChange = onChange;
    }

    @Override
    public boolean isItemValid(int slot, ItemStack stack) {
        return VillageNeeds.isCurrency(stack);
    }

    @Override
    protected void onContentsChanged(int slot) {
        onChange.run();
    }

    public long totalFragments() {
        long total = 0L;
        for (int i = 0; i < getSlots(); i++) {
            ItemStack stack = getStackInSlot(i);
            total += EmeraldDenomination.resolveFragmentValue(stack.getItem()) * stack.getCount();
        }
        return total;
    }

    public boolean canAdd(long amount) {
        return layout(totalFragments() + amount).size() <= SLOTS;
    }

    /** Adds value as coins. Changes nothing and returns false if it wouldn't fit. */
    public boolean add(long amount) {
        List<ItemStack> target = layout(totalFragments() + amount);
        if (target.size() > SLOTS) return false;
        write(target);
        return true;
    }

    public boolean canSpend(long amount) {
        return totalFragments() >= amount;
    }

    /** Deducts value from stored coins and re-condenses remaining change. */
    public boolean spend(long amount) {
        if (amount <= 0L) return true;
        long current = totalFragments();
        if (current < amount) return false;
        write(layout(current - amount));
        return true;
    }

    public void condense() {
        List<ItemStack> target = layout(totalFragments());
        if (target.size() <= SLOTS) write(target);
    }

    private void write(List<ItemStack> target) {
        for (int i = 0; i < SLOTS; i++) {
            ItemStack wanted = i < target.size() ? target.get(i) : ItemStack.EMPTY;
            if (!ItemStack.matches(getStackInSlot(i), wanted)) {
                setStackInSlot(i, wanted);
            }
        }
    }

    /** Largest-first stacks for a value; stops early once it no longer fits. */
    private static List<ItemStack> layout(long fragments) {
        List<ItemStack> out = new ArrayList<>();
        for (Map.Entry<EmeraldDenomination, Long> entry : EmeraldDenomination.breakdownFragments(fragments).entrySet()) {
            Item item = entry.getKey().resolveItem();
            long left = entry.getValue();
            while (left > 0L && out.size() <= SLOTS) {
                int count = (int) Math.min(left, item.getDefaultMaxStackSize());
                out.add(new ItemStack(item, count));
                left -= count;
            }
        }
        return out;
    }
}
