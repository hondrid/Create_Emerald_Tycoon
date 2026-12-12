package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.registry.ModItems;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

public final class CurrencyMath {
    public static final long FRAGMENTS_PER_EMERALD = 9L;
    public static final long FRAGMENTS_PER_EMERALD_BLOCK = 9L * FRAGMENTS_PER_EMERALD; // 81
    public static final long FRAGMENTS_PER_ENCHANTED_BLOCK = 18L * FRAGMENTS_PER_EMERALD; // 162
    public static final long FRAGMENTS_PER_COMPRESSED_BLOCK = 64L * FRAGMENTS_PER_EMERALD; // 576
    public static final long FRAGMENTS_PER_ECE_BLOCK = 128L * FRAGMENTS_PER_EMERALD; // 1,152

    private CurrencyMath() {}

    /**
     * Ordered largest-to-smallest so greedy payouts minimize stack clutter.
     */
    public enum Denomination {
    	ECE_BLOCK(FRAGMENTS_PER_ECE_BLOCK, ModItems.ECE_BLOCK::get),
        COMPRESSED_BLOCK(FRAGMENTS_PER_COMPRESSED_BLOCK, ModItems.COMPRESSED_EMERALD_BLOCK::get),
        ENCHANTED_BLOCK(FRAGMENTS_PER_ENCHANTED_BLOCK, ModItems.ENCHANTED_EMERALD_BLOCK::get),
        EMERALD_BLOCK(FRAGMENTS_PER_EMERALD_BLOCK, () -> Items.EMERALD_BLOCK),
        EMERALD(FRAGMENTS_PER_EMERALD, () -> Items.EMERALD),
        FRAGMENT(1L, ModItems.EMERALD_FRAGMENT::get);

        private final long fragments;
        private final Supplier<Item> itemSupplier;

        Denomination(long fragments, Supplier<Item> itemSupplier) {
            this.fragments = fragments;
            this.itemSupplier = itemSupplier;
        }

        public long fragments() {
            return fragments;
        }

        public Item item() {
            return itemSupplier.get();
        }

        public static List<Denomination> descending() {
            return List.of(
                    ECE_BLOCK,
                    COMPRESSED_BLOCK,
                    ENCHANTED_BLOCK,
                    EMERALD_BLOCK,
                    EMERALD,
                    FRAGMENT
            );
        }
    }

    /**
     * Calculates total emerald fragments currently held in a player's inventory.
     */
    public static long countInventoryFragments(Player player) {
        long total = 0L;
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) continue;
            Denomination denom = findDenomination(stack.getItem());
            if (denom != null) {
                total += denom.fragments() * (long) stack.getCount();
            }
        }
        return total;
    }

    public static Denomination findDenomination(Item item) {
        for (Denomination denom : Denomination.descending()) {
            if (denom.item() == item) {
                return denom;
            }
        }
        return null;
    }

    /**
     * Moves up to {@code requestedFragments} from the player's inventory into {@code targetEconomy}.
     * If a player hands in a larger denomination than needed, excess fragments are refunded
     * using smaller denominations so no value is lost.
     *
     * @return actual fragments deposited into the village bank
     */
    public static long depositFromPlayer(Player player, VillageEconomy targetEconomy, long requestedFragments) {
        if (requestedFragments <= 0L || player.level().isClientSide()) {
            return 0L;
        }

        long available = countInventoryFragments(player);
        long toDeposit = Math.min(available, requestedFragments);
        if (toDeposit <= 0L) {
            return 0L;
        }

        long collected = 0L;
        Inventory inv = player.getInventory();

        // Collect currency items until we have at least `toDeposit` fragments
        for (Denomination denom : Denomination.descending().stream()
                .sorted(Comparator.comparingLong(Denomination::fragments)).toList()) {
            if (collected >= toDeposit) break;

            for (int i = 0; i < inv.getContainerSize(); i++) {
                if (collected >= toDeposit) break;
                ItemStack stack = inv.getItem(i);
                if (stack.isEmpty() || stack.getItem() != denom.item()) continue;

                long neededStacks = (toDeposit - collected + denom.fragments() - 1L) / denom.fragments();
                int takeCount = (int) Math.min((long) stack.getCount(), neededStacks);
                stack.shrink(takeCount);
                if (stack.isEmpty()) {
                    inv.setItem(i, ItemStack.EMPTY);
                }
                collected += denom.fragments() * (long) takeCount;
            }
        }

        long changeToReturn = collected - toDeposit;
        if (changeToReturn > 0L) {
            giveFragmentsToPlayer(player, changeToReturn);
        }

        targetEconomy.addEmeraldFragments(toDeposit);
        inv.setChanged();
        return toDeposit;
    }

    /**
     * Withdraws up to {@code requestedFragments} from {@code targetEconomy} and gives physical
     * currency stacks to the player (dropping any overflow if the inventory is full).
     *
     * @return actual fragments withdrawn
     */
    public static long withdrawToPlayer(Player player, VillageEconomy targetEconomy, long requestedFragments) {
        if (requestedFragments <= 0L || player.level().isClientSide()) {
            return 0L;
        }

        long available = targetEconomy.getEmeraldFragments();
        long toWithdraw = Math.min(available, requestedFragments);
        if (toWithdraw <= 0L) {
            return 0L;
        }

        targetEconomy.removeEmeraldFragments(toWithdraw);
        giveFragmentsToPlayer(player, toWithdraw);
        return toWithdraw;
    }

    public static void giveFragmentsToPlayer(Player player, long fragments) {
        long remaining = fragments;
        for (Denomination denom : Denomination.descending()) {
            if (remaining < denom.fragments()) continue;
            long count = remaining / denom.fragments();
            remaining %= denom.fragments();

            while (count > 0L) {
                int stackSize = (int) Math.min(count, (long) denom.item().getDefaultMaxStackSize());
                ItemStack stack = new ItemStack(denom.item(), stackSize);
                if (!player.getInventory().add(stack)) {
                    player.drop(stack, false);
                }
                count -= stackSize;
            }
        }
    }

    /**
     * Takes exactly {@code cost} fragments, smallest denominations first, and returns change.
     * Takes nothing and returns false if the player can't afford it.
     */
    public static boolean payFromInventory(Player player, long cost) {
        if (cost <= 0L) return true;
        if (countInventoryFragments(player) < cost) return false;

        Inventory inv = player.getInventory();
        List<Denomination> order = Denomination.descending();
        long collected = 0L;
        for (int d = order.size() - 1; d >= 0 && collected < cost; d--) {
            Denomination denom = order.get(d);
            for (int i = 0; i < inv.getContainerSize() && collected < cost; i++) {
                ItemStack stack = inv.getItem(i);
                if (stack.isEmpty() || stack.getItem() != denom.item()) continue;
                long needed = (cost - collected + denom.fragments() - 1L) / denom.fragments();
                int taken = (int) Math.min(stack.getCount(), needed);
                stack.shrink(taken);
                collected += denom.fragments() * taken;
            }
        }

        giveFragmentsToPlayer(player, collected - cost);
        inv.setChanged();
        return true;
    }

    /**
     * Formats fragments cleanly, e.g., "14.555..." or "12 em + 4/9".
     */
    public static String formatEmeralds(long fragments) {
        boolean negative = fragments < 0L;
        long abs = Math.abs(fragments);
        long wholeEmeralds = abs / FRAGMENTS_PER_EMERALD;
        long remFragments = abs % FRAGMENTS_PER_EMERALD;
        String sign = negative ? "-" : "";
        if (remFragments == 0L) {
            return sign + wholeEmeralds + " Emerald" + (wholeEmeralds == 1L ? "" : "s");
        }
        return sign + wholeEmeralds + " Emerald" + (wholeEmeralds == 1L ? "" : "s")
                + " " + remFragments + "/" + FRAGMENTS_PER_EMERALD;
    }
}