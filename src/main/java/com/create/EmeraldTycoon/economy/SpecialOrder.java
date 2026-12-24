package com.create.EmeraldTycoon.economy;

import java.util.UUID;

/**
 * A special item a player ordered from a villager. It is self-contained: the finished item (resultData, the item
 * with its enchantments as SNBT) and the ingredients (inputs, "modid:item=amount;...") are saved with the order, so
 * editing the specials files later never changes an order that is already placed.
 *
 * daysLeft is -1 while the order waits for its ingredients to be in the village stock. Once the villager has taken
 * them it counts down the days the item takes, and the finished item joins the village stock.
 */
public record SpecialOrder(
        UUID id,
        UUID villageId,
        UUID villagerId,
        UUID ownerId,
        String ownerName,
        String resultData,
        String inputs,
        int daysTotal,
        int daysLeft,
        long feePaid,
        int createdDay
) {
    public static final int WAITING = -1;

    public boolean started() {
        return daysLeft != WAITING;
    }

    public SpecialOrder withDaysLeft(int days) {
        return new SpecialOrder(id, villageId, villagerId, ownerId, ownerName, resultData, inputs,
                daysTotal, days, feePaid, createdDay);
    }
}
