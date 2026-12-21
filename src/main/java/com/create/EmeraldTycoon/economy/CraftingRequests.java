package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Crafting requests: a player pays an emerald fee and a villager crafts the item over the following days,
 * taking the ingredients from the VILLAGE STOCK and putting the result back into it. That is how items that no
 * profession makes can enter a village's economy.
 *
 * The fee is the item's catalog base value x items made x requestFeeMultiplier, charged up front and paid into
 * the village bank. Each villager completes up to requestCraftsPerDay crafts a day, oldest request first, on top
 * of their normal job. A craft only happens when the stock covers its ingredients; otherwise the request waits.
 * Only crafting-grid recipes are allowed (see CraftingCatalog), minus the server's blacklist.
 */
public final class CraftingRequests {
    private CraftingRequests() {}

    /** problem is empty when the item can be requested. fee is in emerald fragments. */
    public record Quote(long fee, int resultCount, String problem) {}

    /** Everything about an order that does not depend on the village's stock: whether it is allowed, and its price. */
    public static Quote quote(ServerLevel level, ResourceLocation resultId, int crafts) {
        if (!EmeraldTycoonConfig.REQUESTS_ENABLED.get()) {
            return new Quote(0L, 0, "Crafting requests are turned off on this server.");
        }
        if (!BuiltInRegistries.ITEM.containsKey(resultId)) {
            return new Quote(0L, 0, "Unknown item.");
        }
        Item result = BuiltInRegistries.ITEM.get(resultId);
        if (!RequestFilter.allowed(RequestFilter.configured(), result)) {
            return new Quote(0L, 0, "That item can't be requested on this server.");
        }
        List<CraftingCatalog.Recipe> recipes =
                CraftingCatalog.recipesFor(level.getRecipeManager(), level.registryAccess(), resultId);
        if (recipes.isEmpty()) {
            return new Quote(0L, 0, "That can't be made on a crafting grid.");
        }
        int count = Mth.clamp(crafts, 1, EmeraldTycoonConfig.REQUEST_MAX_CRAFTS.get());
        int perCraft = recipes.get(0).resultCount();
        double multiplier = EmeraldTycoonConfig.REQUEST_FEE_MULTIPLIER.get();
        long fee = 0L;
        if (multiplier > 0.0) {
            long value = PriceCatalog.resolve(result).base();
            fee = Math.max(count, Math.round(value * (double) perCraft * count * multiplier));
        }
        return new Quote(fee, perCraft, "");
    }

    /** Places an order. Returns a one-line status message for the player. */
    public static String place(
            ServerLevel level,
            ServerPlayer player,
            VillageEconomy economy,
            Villager villager,
            ResourceLocation resultId,
            int crafts
    ) {
        String name = VillagerNames.nameFor(villager.getUUID());
        VillagerProfession profession = villager.getVillagerData().getProfession();
        if (profession == VillagerProfession.NONE || profession == VillagerProfession.NITWIT) {
            return name + " has no profession and can't craft.";
        }
        int count = Mth.clamp(crafts, 1, EmeraldTycoonConfig.REQUEST_MAX_CRAFTS.get());
        Quote quote = quote(level, resultId, count);
        if (!quote.problem().isEmpty()) {
            return quote.problem();
        }
        if (EconomyDatabaseManager.countRequestsForVillager(villager.getUUID()) >= EmeraldTycoonConfig.REQUEST_MAX_QUEUE.get()) {
            return name + " already has a full queue of requests.";
        }
        if (CurrencyMath.countInventoryFragments(player) < quote.fee()) {
            return "You need " + GeneralMarketMenu.formatFragments(quote.fee()) + " to place that order.";
        }

        // Save the order first, so a database problem never costs the player anything
        int day = (int) (level.getDayTime() / 24000L);
        String owner = player.getGameProfile().getName();
        CraftingRequest request = new CraftingRequest(UUID.randomUUID(), economy.getVillageId(), villager.getUUID(),
                player.getUUID(), owner, resultId, quote.resultCount(), count, 0, quote.fee(), day);
        if (!EconomyDatabaseManager.insertRequest(request)) {
            return "The order couldn't be saved. Nothing was charged.";
        }
        if (!CurrencyMath.payFromInventory(player, quote.fee())) {
            EconomyDatabaseManager.deleteRequest(request.id());
            return "You need " + GeneralMarketMenu.formatFragments(quote.fee()) + " to place that order.";
        }
        if (quote.fee() > 0L) {
            economy.addEmeraldFragments(quote.fee());
            VillageEconomySaveData.get(level).markEconomyDirty();
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
        }

        Item result = BuiltInRegistries.ITEM.get(resultId);
        int units = quote.resultCount() * count;
        VillagerLog.add(economy.getVillageId(), villager.getUUID(), day,
                owner + " asked for " + units + "x " + itemName(result) + ".");

        int perDay = EmeraldTycoonConfig.REQUEST_CRAFTS_PER_DAY.get();
        int days = (count + perDay - 1) / perDay;
        String message = name + " will craft " + units + "x " + itemName(result)
                + " for " + GeneralMarketMenu.formatFragments(quote.fee())
                + " (about " + days + (days == 1 ? " day)." : " days).");
        if (isWaiting(level, economy, request)) {
            message += " Waiting on ingredients in the village stock.";
        }
        return message;
    }

    /** Cancels an order and refunds the fee for unfinished crafts. Returns a one-line status message. */
    public static String cancel(ServerLevel level, ServerPlayer player, VillageEconomy economy, UUID requestId) {
        CraftingRequest request = EconomyDatabaseManager.findRequest(requestId);
        if (request == null || !request.villageId().equals(economy.getVillageId())) {
            return "That request is already finished.";
        }
        if (!request.ownerId().equals(player.getUUID()) && !player.hasPermissions(2)) {
            return "Only " + request.ownerName() + " can cancel that request.";
        }
        int remaining = request.total() - request.done();
        EconomyDatabaseManager.deleteRequest(request.id());

        // The refund comes out of the village bank, so it is capped at what the bank still holds
        long refund = request.total() > 0 ? request.feePaid() * remaining / request.total() : 0L;
        refund = Math.min(refund, economy.getEmeraldFragments());
        if (refund > 0L && economy.removeEmeraldFragments(refund)) {
            CurrencyMath.giveFragmentsToPlayer(player, refund);
            VillageEconomySaveData.get(level).markEconomyDirty();
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
            return "Request cancelled. " + GeneralMarketMenu.formatFragments(refund) + " refunded.";
        }
        return "Request cancelled.";
    }

    /** One in-game day of crafting for the village. Called from DailyVillageEconomy at the end of each day. */
    public static void processDay(ServerLevel level, VillageEconomy economy, List<Villager> villagers, int day) {
        List<CraftingRequest> requests = EconomyDatabaseManager.getRequests(economy.getVillageId());
        if (requests.isEmpty()) {
            return;
        }
        int perDay = EmeraldTycoonConfig.REQUEST_CRAFTS_PER_DAY.get();
        Set<UUID> present = new HashSet<>();
        for (Villager villager : villagers) {
            present.add(villager.getUUID());
        }
        Map<UUID, Integer> budget = new HashMap<>();

        for (CraftingRequest request : requests) {
            if (!present.contains(request.villagerId())) {
                continue;   // not around today; the order waits (the owner can cancel it for a refund)
            }
            int left = budget.getOrDefault(request.villagerId(), perDay);
            int want = Math.min(left, request.total() - request.done());
            if (want <= 0) {
                continue;
            }
            List<CraftingCatalog.Recipe> recipes = CraftingCatalog.recipesFor(
                    level.getRecipeManager(), level.registryAccess(), request.item());
            int crafted = 0;
            while (crafted < want && craftOne(economy, recipes)) {
                crafted++;
            }
            if (crafted == 0) {
                continue;   // the stock does not cover the ingredients; wait for it
            }
            budget.put(request.villagerId(), left - crafted);
            economy.addItemStock(request.item(), request.resultCount() * crafted);

            int done = request.done() + crafted;
            String what = request.resultCount() * crafted + "x " + itemName(BuiltInRegistries.ITEM.get(request.item()));
            if (done >= request.total()) {
                EconomyDatabaseManager.deleteRequest(request.id());
                VillagerLog.add(economy.getVillageId(), request.villagerId(), day,
                        "Finished the order for " + request.ownerName() + " (" + what + " today).");
            } else {
                EconomyDatabaseManager.setRequestDone(request.id(), done);
                VillagerLog.add(economy.getVillageId(), request.villagerId(), day,
                        "Crafted " + what + " for " + request.ownerName() + " (" + done + "/" + request.total() + ").");
            }
        }
    }

    /** True when the village stock cannot cover a single craft of this request right now. */
    public static boolean isWaiting(ServerLevel level, VillageEconomy economy, CraftingRequest request) {
        return isWaiting(level, economy, request.item());
    }

    /** True when the village stock cannot cover a single craft of this item right now. */
    public static boolean isWaiting(ServerLevel level, VillageEconomy economy, ResourceLocation item) {
        List<CraftingCatalog.Recipe> recipes = CraftingCatalog.recipesFor(
                level.getRecipeManager(), level.registryAccess(), item);
        for (CraftingCatalog.Recipe recipe : recipes) {
            if (plan(economy, recipe) != null) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ helpers

    /** Takes one craft's ingredients from the stock using the first recipe the stock can cover. */
    private static boolean craftOne(VillageEconomy economy, List<CraftingCatalog.Recipe> recipes) {
        for (CraftingCatalog.Recipe recipe : recipes) {
            Map<ResourceLocation, Integer> take = plan(economy, recipe);
            if (take == null) {
                continue;
            }
            take.forEach((id, count) -> {
                economy.removeItemStock(id, count);
                // Buckets, bottles and the like go back into the village stock
                ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(id));
                if (stack.hasCraftingRemainingItem()) {
                    ItemStack remainder = stack.getCraftingRemainingItem();
                    economy.addItemStock(BuiltInRegistries.ITEM.getKey(remainder.getItem()),
                            count * Math.max(1, remainder.getCount()));
                }
            });
            return true;
        }
        return false;
    }

    /**
     * Which stock items one craft of the recipe would use, or null if the stock cannot cover it. An ingredient
     * that accepts several items (any planks, any wool) is covered by the ones the village holds the most of,
     * mixing types when needed, like a real crafting grid.
     */
    @Nullable
    private static Map<ResourceLocation, Integer> plan(VillageEconomy economy, CraftingCatalog.Recipe recipe) {
        Map<ResourceLocation, Integer> take = new LinkedHashMap<>();
        for (CraftingCatalog.Req req : recipe.reqs()) {
            List<ResourceLocation> options = new ArrayList<>(req.options());
            options.sort(Comparator.comparingInt(
                    (ResourceLocation option) -> economy.getItemStock(option) - take.getOrDefault(option, 0)).reversed());
            int need = req.count();
            for (ResourceLocation option : options) {
                if (need <= 0) {
                    break;
                }
                int left = economy.getItemStock(option) - take.getOrDefault(option, 0);
                if (left <= 0) {
                    continue;
                }
                int use = Math.min(left, need);
                take.merge(option, use, Integer::sum);
                need -= use;
            }
            if (need > 0) {
                return null;
            }
        }
        return take;
    }

    private static String itemName(Item item) {
        return item.getDescription().getString();
    }
}
