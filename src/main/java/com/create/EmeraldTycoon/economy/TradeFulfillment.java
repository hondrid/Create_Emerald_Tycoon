package com.create.EmeraldTycoon.economy;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Runs a villager's real MerchantOffer on behalf of a player, so vanilla XP and level-up rules apply
 * (Villager#notifyTrade adds the offer's XP and schedules the level-up).
 *
 * Economy hook: non-currency items the player pays are added to the village stock (the village "consumes"
 * them into its big chest). Emeralds and other currency are NOT credited to the bank; they are consumed
 * exactly like vanilla. Crediting them would let players withdraw them again for free trades.
 */
public final class TradeFulfillment {
    private TradeFulfillment() {}

    /** Returns a one-line status message for the player. */
    public static String fulfill(
            ServerLevel level,
            ServerPlayer player,
            BlockPos market,
            @Nullable VillageEconomy economy,
            UUID villagerId,
            int offerIndex,
            int times
    ) {
        Villager villager = VillagerRoster.find(level, market, villagerId);
        if (villager == null) {
            return "That villager isn't nearby any more.";
        }
        String name = VillagerNames.nameFor(villagerId);

        MerchantOffers offers = villager.getOffers();
        if (offerIndex < 0 || offerIndex >= offers.size()) {
            return name + " no longer offers that trade.";
        }
        MerchantOffer offer = offers.get(offerIndex);
        Inventory inv = player.getInventory();

        int xpBefore = villager.getVillagerXp();
        int done = 0;
        String stopReason = null;

        for (int n = 0; n < times; n++) {
            if (offer.isOutOfStock()) {
                stopReason = "out of stock";
                break;
            }
            ItemStack costA = offer.getCostA();
            ItemStack costB = offer.getCostB();
            if (!canAfford(inv, costA, costB)) {
                stopReason = "you're missing items";
                break;
            }

            removeFromInventory(inv, costA);
            removeFromInventory(inv, costB);
            if (economy != null) {
                creditVillage(economy, costA);
                creditVillage(economy, costB);
            }

            ItemStack result = offer.getResult().copy();
            if (!inv.add(result)) {
                player.drop(result, false);   // whatever didn't fit
            }
            villager.notifyTrade(offer);      // +1 use, villager XP, schedules level-up
            done++;
        }

        if (done == 0) {
            return name + ": " + (stopReason != null ? stopReason : "nothing traded") + ".";
        }

        inv.setChanged();
        player.inventoryMenu.broadcastChanges();
        villager.playSound(SoundEvents.VILLAGER_YES, 1.0f, villager.getVoicePitch());
        if (economy != null) {
            VillageEconomySaveData.get(level).markEconomyDirty();
            VillagerLog.add(economy.getVillageId(), villagerId, (int) (level.getDayTime() / 24000L),
                    "Traded with " + player.getGameProfile().getName() + " (x" + done + ").");
        }

        int gained = villager.getVillagerXp() - xpBefore;
        int next = VillagerRoster.nextLevelXp(villager.getVillagerData().getLevel());
        StringBuilder msg = new StringBuilder(name).append(": traded x").append(done)
                .append(" (+").append(gained).append(" XP)");
        if (next >= 0 && villager.getVillagerXp() >= next) {
            msg.append(" - leveling up!");
        }
        if (stopReason != null) {
            msg.append(", then ").append(stopReason);
        }
        return msg.toString();
    }

    private static void creditVillage(VillageEconomy economy, ItemStack paid) {
        if (paid.isEmpty() || VillageNeeds.isCurrency(paid)) {
            return;
        }
        economy.addItemStock(BuiltInRegistries.ITEM.getKey(paid.getItem()), paid.getCount());
    }

    private static boolean canAfford(Inventory inv, ItemStack a, ItemStack b) {
        if (a.isEmpty()) {
            return false;
        }
        if (!b.isEmpty() && ItemStack.isSameItemSameComponents(a, b)) {
            return count(inv, a) >= a.getCount() + b.getCount();
        }
        return count(inv, a) >= a.getCount() && (b.isEmpty() || count(inv, b) >= b.getCount());
    }

    /** Counts only the 36 main slots, so equipped armor and the offhand can never be taken as payment. */
    private static int count(Inventory inv, ItemStack match) {
        int total = 0;
        for (ItemStack stack : inv.items) {
            if (!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, match)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static void removeFromInventory(Inventory inv, ItemStack cost) {
        if (cost.isEmpty()) {
            return;
        }
        int remaining = cost.getCount();
        for (ItemStack stack : inv.items) {
            if (remaining <= 0) {
                break;
            }
            if (!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, cost)) {
                int take = Math.min(stack.getCount(), remaining);
                stack.shrink(take);
                remaining -= take;
            }
        }
    }
}
