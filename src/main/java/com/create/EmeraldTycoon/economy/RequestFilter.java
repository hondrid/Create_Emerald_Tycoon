package com.create.EmeraldTycoon.economy;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import com.create.EmeraldTycoon.economy.RequestLists;

import java.util.List;

/**
 * Decides which items players may commission. An item is allowed when, in this order:
 *
 *   1. it is not emerald currency (never allowed, villagers must not mint money),
 *   2. it is not on the blacklist (the blacklist always wins),
 *   3. it is a vanilla block ("minecraft:" items that place a block) and requestVanillaBlocks is true,
 *      or it is on the whitelist.
 *
 * Whitelist and blacklist entries are item ids ("minecraft:iron_pickaxe"), item tags ("#c:ores") or a whole
 * mod ("modid:*"). They live in config/emeraldtycoon/requests/whitelist.json and blacklist.json (see RequestLists).
 * The rules are sent to clients so the Requests tab shows the same items; the server always checks again.
 */
public final class RequestFilter {
    private RequestFilter() {}

    /** A snapshot of the server's request rules. Records compare by value, so clients can detect changes. */
    public record Rules(List<String> blacklist, List<String> whitelist, boolean vanillaBlocks) {}

    /** The server's rules: requests/whitelist.json, requests/blacklist.json and the requestVanillaBlocks config option. */
    public static Rules configured() {
        return RequestLists.current();
    }

    public static boolean allowed(Rules rules, Item item) {
        if (EmeraldDenomination.isDenomination(item)) {
            return false;
        }
        if (listed(rules.blacklist(), item)) {
            return false;
        }
        if (rules.vanillaBlocks() && isVanillaBlock(item)) {
            return true;
        }
        return listed(rules.whitelist(), item);
    }

    /** True for items from the base game that place a block (planks, chests, torches, ...). */
    public static boolean isVanillaBlock(Item item) {
        return item instanceof BlockItem
                && BuiltInRegistries.ITEM.getKey(item).getNamespace().equals(ResourceLocation.DEFAULT_NAMESPACE);
    }

    private static boolean listed(List<String> entries, Item item) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(item);
        for (String raw : entries) {
            String entry = raw == null ? "" : raw.trim();
            if (entry.isEmpty()) {
                continue;
            }
            if (entry.startsWith("#")) {
                ResourceLocation tag = ResourceLocation.tryParse(entry.substring(1));
                if (tag != null && new ItemStack(item).is(TagKey.create(Registries.ITEM, tag))) {
                    return true;
                }
            } else if (entry.endsWith(":*")) {
                if (id.getNamespace().equals(entry.substring(0, entry.length() - 2))) {
                    return true;
                }
            } else {
                ResourceLocation exact = ResourceLocation.tryParse(entry);
                if (exact != null && exact.equals(id)) {
                    return true;
                }
            }
        }
        return false;
    }
}
