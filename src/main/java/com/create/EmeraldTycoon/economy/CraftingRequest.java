package com.create.EmeraldTycoon.economy;

import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * An open crafting order: a villager makes {@code total} crafts of {@code item}, {@code resultCount} items each,
 * from the village stock. {@code feePaid} (emerald fragments) was charged up front and is what a cancel
 * refunds from, pro rata for the crafts that never happened.
 */
public record CraftingRequest(
        UUID id,
        UUID villageId,
        UUID villagerId,
        UUID ownerId,
        String ownerName,
        ResourceLocation item,
        int resultCount,
        int total,
        int done,
        long feePaid,
        int createdDay
) {}
