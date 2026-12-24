package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Villager wishes. From time to time a villager asks for an item their profession values (see SpecialOffers, the
 * "wishes" lists). A player who hands it over from the Requests tab gets nothing but the villager's gratitude: the
 * villager is delighted for wishBonusDays days, which adds wishComfortBonus to their personal comfort (their
 * Chronicle page) and, shared across all villagers, to the village's comfort. The item joins the village stock.
 *
 * Both the wish and the delight are stored on the villager itself, so they follow it and vanish when it dies.
 * Days are in-game days (day time / 24000).
 */
public final class VillagerWishes {
    private VillagerWishes() {}

    private static final String WISH = "emeraldtycoon_wish";
    private static final String DELIGHT_UNTIL = "emeraldtycoon_delight_until";

    /** untilDay is the last day the wish can still be granted. */
    public record Wish(ResourceLocation item, int amount, int untilDay) {
        public int daysLeft(int today) {
            return Math.max(0, untilDay - today);
        }
    }

    public static int today(Level level) {
        return (int) (level.getDayTime() / 24000L);
    }

    /** The villager's open wish, or null. A wish that has run out is cleared. */
    @Nullable
    public static Wish current(Villager villager, int today) {
        CompoundTag data = villager.getPersistentData();
        if (!data.contains(WISH)) {
            return null;
        }
        CompoundTag tag = data.getCompound(WISH);
        ResourceLocation item = ResourceLocation.tryParse(tag.getString("Item"));
        Wish wish = item == null ? null : new Wish(item, Math.max(1, tag.getInt("Amount")), tag.getInt("Until"));
        if (wish == null || !BuiltInRegistries.ITEM.containsKey(wish.item()) || wish.untilDay() < today) {
            data.remove(WISH);
            return null;
        }
        return wish;
    }

    /** Days of delight left, 0 when the villager is not delighted. */
    public static int delightDaysLeft(Villager villager, int today) {
        return Math.max(0, villager.getPersistentData().getInt(DELIGHT_UNTIL) - today);
    }

    public static float comfortBonus(Villager villager, int today) {
        return delightDaysLeft(villager, today) > 0 ? EmeraldTycoonConfig.WISH_COMFORT_BONUS.get().floatValue() : 0.0f;
    }

    /**
     * Once a day: wishes that ran out are forgotten, and villagers without one may ask for something.
     * The caller only runs this for the real current day, not while catching up on days nobody was there for.
     */
    public static void processDay(ServerLevel level, VillageEconomy economy, List<Villager> villagers, int day) {
        int today = today(level);
        double chance = EmeraldTycoonConfig.WISH_CHANCE_PER_DAY.get();
        for (Villager villager : villagers) {
            boolean hadWish = villager.getPersistentData().contains(WISH);
            Wish open = current(villager, today);
            if (hadWish && open == null) {
                VillagerLog.add(economy.getVillageId(), villager.getUUID(), day, "Gave up hoping for what they wished for.");
            }
            if (open != null || chance <= 0.0 || level.random.nextDouble() >= chance) {
                continue;
            }
            List<SpecialOffers.Wish> options = SpecialOffers.wishesFor(villager);
            if (options.isEmpty()) {
                continue;
            }
            SpecialOffers.Wish pick = options.get(level.random.nextInt(options.size()));
            CompoundTag tag = new CompoundTag();
            tag.putString("Item", BuiltInRegistries.ITEM.getKey(pick.item()).toString());
            tag.putInt("Amount", pick.amount());
            tag.putInt("Until", today + EmeraldTycoonConfig.WISH_LIFETIME_DAYS.get());
            villager.getPersistentData().put(WISH, tag);
            VillagerLog.add(economy.getVillageId(), villager.getUUID(), day,
                    "Wishes for " + pick.amount() + "x " + pick.item().getDescription().getString() + ".");
        }
    }

    /** A player hands over what the villager wished for. Returns a one-line status message. */
    public static String give(ServerLevel level, ServerPlayer player, VillageEconomy economy, Villager villager) {
        int today = today(level);
        String name = VillagerNames.nameFor(villager.getUUID());
        Wish wish = current(villager, today);
        if (wish == null) {
            return name + " isn't wishing for anything right now.";
        }
        Item item = BuiltInRegistries.ITEM.get(wish.item());
        String what = wish.amount() + "x " + item.getDescription().getString();
        if (!takeFromPlayer(player, item, wish.amount())) {
            return "You need " + what + " in your inventory for " + name + ".";
        }
        economy.addItemStock(wish.item(), wish.amount());
        VillageEconomySaveData.get(level).markEconomyDirty();

        villager.getPersistentData().remove(WISH);
        int days = EmeraldTycoonConfig.WISH_BONUS_DAYS.get();
        villager.getPersistentData().putInt(DELIGHT_UNTIL, today + days);
        VillagerLog.add(economy.getVillageId(), villager.getUUID(), today,
                player.getGameProfile().getName() + " gave them " + what + ". They are delighted.");
        player.getInventory().setChanged();
        player.inventoryMenu.broadcastChanges();
        return name + " is delighted with " + what + "! Happier for " + days + (days == 1 ? " day." : " days.");
    }

    /** Takes plain items only, so named or enchanted gear is never handed over by accident. */
    private static boolean takeFromPlayer(ServerPlayer player, Item item, int amount) {
        int have = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(item) && ItemData.isPlain(stack)) {
                have += stack.getCount();
            }
        }
        if (have < amount) {
            return false;
        }
        int left = amount;
        for (int i = 0; i < 36 && left > 0; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.is(item) && ItemData.isPlain(stack)) {
                int take = Math.min(left, stack.getCount());
                stack.shrink(take);
                left -= take;
            }
        }
        return true;
    }
}
