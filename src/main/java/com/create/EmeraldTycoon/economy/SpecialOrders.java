package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Special orders: a player pays an emerald fee and a villager makes a special item (an enchanted pickaxe from a
 * smith, an enchanted book from a librarian...) from what their profession offers, see SpecialOffers.
 *
 * The fee is the finished item's value (enchantments count, see ItemData.valueFactor) x requestFeeMultiplier,
 * charged up front and paid into the village bank. The ingredients come out of the VILLAGE STOCK: the order waits
 * until the stock holds all of them, the villager takes them and works for the item's number of days, and the
 * finished item, enchantments kept, joins the village stock. A villager works on one order at a time, oldest first.
 * An order that has not started can be cancelled for a full refund; once the ingredients are taken it cannot.
 */
public final class SpecialOrders {
    private SpecialOrders() {}

    /** The fee, in emerald fragments, for a finished item. */
    public static long fee(ItemStack result) {
        double multiplier = EmeraldTycoonConfig.REQUEST_FEE_MULTIPLIER.get();
        if (multiplier <= 0.0) {
            return 0L;
        }
        double value = PriceCatalog.resolve(result.getItem()).base() * ItemData.valueFactor(result);
        return Math.max(1L, Math.round(value * multiplier));
    }

    /** Places an order. Returns a one-line status message for the player. */
    public static String place(
            ServerLevel level,
            ServerPlayer player,
            VillageEconomy economy,
            Villager villager,
            String offerKey
    ) {
        if (!EmeraldTycoonConfig.REQUESTS_ENABLED.get()) {
            return "Special orders are turned off on this server.";
        }
        String name = VillagerNames.nameFor(villager.getUUID());
        SpecialOffers.Offer offer = null;
        for (SpecialOffers.Offer candidate : SpecialOffers.offersFor(villager)) {
            if (candidate.key().equals(offerKey)) {
                offer = candidate;
                break;
            }
        }
        if (offer == null) {
            return name + " doesn't make that.";
        }
        if (offer.tier() > villager.getVillagerData().getLevel()) {
            return name + " can't make that until level " + offer.tier() + ".";
        }
        ItemStack result = offer.result(level.registryAccess());
        if (result.isEmpty()) {
            return "That order is not set up correctly on this server.";
        }
        if (EconomyDatabaseManager.countSpecialOrdersForVillager(villager.getUUID())
                >= EmeraldTycoonConfig.REQUEST_MAX_QUEUE.get()) {
            return name + " already has a full queue of orders.";
        }
        long fee = fee(result);
        if (CurrencyMath.countInventoryFragments(player) < fee) {
            return "You need " + GeneralMarketMenu.formatFragments(fee) + " to place that order.";
        }

        // Save the order first, so a database problem never costs the player anything
        int day = VillagerWishes.today(level);
        String owner = player.getGameProfile().getName();
        SpecialOrder order = new SpecialOrder(UUID.randomUUID(), economy.getVillageId(), villager.getUUID(),
                player.getUUID(), owner, ItemData.encode(result, level.registryAccess()), encodeInputs(offer.inputs()),
                offer.days(), SpecialOrder.WAITING, fee, day);
        if (!EconomyDatabaseManager.insertSpecialOrder(order)) {
            return "The order couldn't be saved. Nothing was charged.";
        }
        if (!CurrencyMath.payFromInventory(player, fee)) {
            EconomyDatabaseManager.deleteSpecialOrder(order.id());
            return "You need " + GeneralMarketMenu.formatFragments(fee) + " to place that order.";
        }
        if (fee > 0L) {
            economy.addEmeraldFragments(fee);
            VillageEconomySaveData.get(level).markEconomyDirty();
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
        }

        VillagerLog.add(economy.getVillageId(), villager.getUUID(), day,
                owner + " ordered " + result.getHoverName().getString() + ".");

        String message = name + " will make " + result.getHoverName().getString()
                + " for " + GeneralMarketMenu.formatFragments(fee) + ".";
        if (!missing(economy, order).isEmpty()) {
            message += " Waiting for ingredients in the village stock.";
        }
        return message;
    }

    /** Cancels an order that has not started and refunds the fee. Returns a one-line status message. */
    public static String cancel(ServerLevel level, ServerPlayer player, VillageEconomy economy, UUID orderId) {
        SpecialOrder order = EconomyDatabaseManager.findSpecialOrder(orderId);
        if (order == null || !order.villageId().equals(economy.getVillageId())) {
            return "That order is already finished.";
        }
        if (!order.ownerId().equals(player.getUUID()) && !player.hasPermissions(2)) {
            return "Only " + order.ownerName() + " can cancel that order.";
        }
        if (order.started()) {
            return "The villager has already started on that one.";
        }
        EconomyDatabaseManager.deleteSpecialOrder(order.id());

        // The refund comes out of the village bank, so it is capped at what the bank still holds
        long refund = Math.min(order.feePaid(), economy.getEmeraldFragments());
        if (refund > 0L && economy.removeEmeraldFragments(refund)) {
            CurrencyMath.giveFragmentsToPlayer(player, refund);
            VillageEconomySaveData.get(level).markEconomyDirty();
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
            return "Order cancelled. " + GeneralMarketMenu.formatFragments(refund) + " refunded.";
        }
        return "Order cancelled.";
    }

    /**
     * One in-game day of work for the village. Called from DailyVillageEconomy at the end of each day with the
     * villagers who are around and free to work.
     */
    public static void processDay(ServerLevel level, VillageEconomy economy, List<Villager> villagers, int day) {
        List<SpecialOrder> orders = EconomyDatabaseManager.getSpecialOrders(economy.getVillageId());
        if (orders.isEmpty()) {
            return;
        }
        Set<UUID> present = new HashSet<>();
        for (Villager villager : villagers) {
            present.add(villager.getUUID());
        }

        // Each villager works on one order: the one already in progress, otherwise the oldest they can start
        Map<UUID, SpecialOrder> working = new LinkedHashMap<>();
        for (SpecialOrder order : orders) {
            if (present.contains(order.villagerId()) && order.started()) {
                working.putIfAbsent(order.villagerId(), order);
            }
        }
        for (SpecialOrder order : orders) {
            if (!present.contains(order.villagerId()) || working.containsKey(order.villagerId()) || order.started()) {
                continue;
            }
            if (takeInputs(economy, order)) {
                SpecialOrder started = order.withDaysLeft(order.daysTotal());
                EconomyDatabaseManager.setSpecialOrderDaysLeft(order.id(), started.daysLeft());
                working.put(order.villagerId(), started);
            }
        }

        for (SpecialOrder order : working.values()) {
            int left = order.daysLeft() - 1;
            if (left > 0) {
                EconomyDatabaseManager.setSpecialOrderDaysLeft(order.id(), left);
                continue;
            }
            ItemStack result = ItemData.decode(order.resultData(), level.registryAccess());
            EconomyDatabaseManager.deleteSpecialOrder(order.id());
            if (result.isEmpty()) {
                // The item can't be read any more (an enchantment from a removed mod). The ingredients are spent and
                // the fee stays in the bank; the villager's diary records it.
                VillagerLog.add(economy.getVillageId(), order.villagerId(), day,
                        "Could not finish the order for " + order.ownerName() + " (the item no longer exists).");
                continue;
            }
            economy.addStack(result, 1);
            VillageEconomySaveData.get(level).markEconomyDirty();
            VillagerLog.add(economy.getVillageId(), order.villagerId(), day,
                    "Finished " + result.getHoverName().getString() + " for " + order.ownerName() + ".");
        }
    }

    // ------------------------------------------------------------------ ingredients

    /** The ingredients the village stock does not cover right now (item -> how many are short). */
    public static Map<ResourceLocation, Integer> missing(VillageEconomy economy, SpecialOrder order) {
        Map<ResourceLocation, Integer> out = new LinkedHashMap<>();
        decodeInputs(order.inputs()).forEach((id, amount) -> {
            int lacking = amount - economy.getItemStock(id);
            if (lacking > 0) {
                out.put(id, lacking);
            }
        });
        return out;
    }

    private static boolean takeInputs(VillageEconomy economy, SpecialOrder order) {
        Map<ResourceLocation, Integer> inputs = decodeInputs(order.inputs());
        for (Map.Entry<ResourceLocation, Integer> entry : inputs.entrySet()) {
            if (economy.getItemStock(entry.getKey()) < entry.getValue()) {
                return false;
            }
        }
        inputs.forEach(economy::removeItemStock);
        return true;
    }

    /** "modid:item=amount;modid:item=amount" */
    static String encodeInputs(List<SpecialOffers.Input> inputs) {
        Map<ResourceLocation, Integer> merged = new LinkedHashMap<>();
        for (SpecialOffers.Input input : inputs) {
            merged.merge(BuiltInRegistries.ITEM.getKey(input.item()), input.amount(), Integer::sum);
        }
        List<String> parts = new ArrayList<>();
        merged.forEach((id, amount) -> parts.add(id + "=" + amount));
        return String.join(";", parts);
    }

    static Map<ResourceLocation, Integer> decodeInputs(String text) {
        Map<ResourceLocation, Integer> out = new LinkedHashMap<>();
        if (text.isEmpty()) {
            return out;
        }
        for (String part : text.split(";")) {
            int eq = part.lastIndexOf('=');
            ResourceLocation id = eq > 0 ? ResourceLocation.tryParse(part.substring(0, eq)) : null;
            if (id == null) {
                continue;
            }
            try {
                out.merge(id, Integer.parseInt(part.substring(eq + 1)), Integer::sum);
            } catch (NumberFormatException ignored) {
                // a damaged entry is skipped
            }
        }
        return out;
    }
}
