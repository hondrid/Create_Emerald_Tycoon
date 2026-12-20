package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;

import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Per-villager diary. Lines are buffered in memory and written to the economy database in one batch
 * (every 30 s, on server stop, and just before the Management Block reads a diary).
 */
public final class VillagerLog {
    private VillagerLog() {}

    public record Entry(UUID villagerId, UUID villageId, int day, String text) {}

    private static final Queue<Entry> PENDING = new ConcurrentLinkedQueue<>();

    public static void add(UUID villageId, UUID villagerId, int day, String text) {
        if (villageId == null || villagerId == null || text == null || text.isBlank()) {
            return;
        }
        PENDING.add(new Entry(villagerId, villageId, day, text.length() > 160 ? text.substring(0, 160) : text));
    }

    public static void flush() {
        if (PENDING.isEmpty()) {
            return;
        }
        List<Entry> batch = new ArrayList<>();
        Entry next;
        while ((next = PENDING.poll()) != null) {
            batch.add(next);
        }
        EconomyDatabaseManager.appendLog(batch);
    }

    /** One line for every villager when the day starts in a festival or a riot. */
    public static void recordVillageMood(ServerLevel level, BlockPos market, VillageEconomy economy,
                                         VillageEconomy.MoodState mood, int day) {
        String text = switch (mood) {
            case FESTIVAL -> "Joined the village festival.";
            case PROTESTING_RIOT -> "Took part in a protest over living conditions.";
            case VIOLENT_RIOT -> "Was caught up in violent unrest.";
            default -> null;
        };
        if (text == null) {
            return;
        }
        for (Villager villager : VillagerRoster.nearby(level, market)) {
            add(economy.getVillageId(), villager.getUUID(), day, text);
        }
    }
}
