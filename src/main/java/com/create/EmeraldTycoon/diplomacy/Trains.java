package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.neoforged.fml.ModList;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Everything the mod asks of Create's trains. Create is optional, so {@link CreateTrains}, the only class that
 * refers to it, is not touched unless it is installed. If an update of Create breaks the link, train travel
 * switches itself off rather than crashing the game.
 */
public final class Trains {
    /** Platforms this close together count as the same stop, since each direction often has its own. */
    static final double SAME_STOP = 32.0;

    private static boolean broken = false;

    private Trains() {}

    /** A station in the Overworld. Stations with the same network are joined by track. */
    public record Station(BlockPos pos, String name, UUID network) {}

    /** A scheduled train and its passenger seats. The driver's seats aren't counted. */
    public record Service(UUID id, String name, int seats, int free) {}

    public static boolean available() {
        return !broken && ModList.get().isLoaded("create");
    }

    private static <T> T ask(Supplier<T> question, T otherwise) {
        if (!available()) return otherwise;
        try {
            return question.get();
        } catch (LinkageError error) {
            broken = true;
            EmeraldTycoonMain.LOGGER.error("This version of Create isn't supported; villagers won't use trains", error);
            return otherwise;
        }
    }

    static List<Station> stations() {
        return ask(() -> CreateTrains.stations(), List.of());
    }

    /** Trains with passenger seats whose schedule stops at both places, the most seats first. */
    static List<Service> services(BlockPos from, BlockPos to) {
        return ask(() -> CreateTrains.services(from, to), List.of());
    }

    /** Length of the shortest way along the track between two stations, in blocks. */
    static double trackDistance(Station from, Station to) {
        double direct = Trip.flatDistance(from.pos(), to.pos());
        return ask(() -> CreateTrains.trackDistance(from, to, direct), direct);
    }

    /**
     * A train standing at {@code from} that goes on to {@code to} and has a free seat.
     *
     * @param wanted the only train to accept, or null for any. Ignored once that train no longer exists.
     */
    @Nullable
    static UUID boardingAt(@Nullable UUID wanted, BlockPos from, BlockPos to) {
        return ask(() -> CreateTrains.boardingAt(wanted, from, to), null);
    }

    static boolean isStoppedAt(UUID train, BlockPos place) {
        return ask(() -> CreateTrains.isStoppedAt(train, place), false);
    }

    /** Seats someone on a part of the train that is in the world. */
    static boolean board(UUID train, Mob mob) {
        return ask(() -> CreateTrains.board(train, mob), false);
    }

    /** Seats someone on a part of the train that is in unloaded chunks, as data. */
    static boolean boardUnloaded(UUID train, CompoundTag passenger) {
        return ask(() -> CreateTrains.boardUnloaded(train, passenger), false);
    }

    static boolean hasUnloadedSeat(UUID train) {
        return ask(() -> CreateTrains.hasUnloadedSeat(train), false);
    }

    static boolean carriesUnloaded(UUID train, UUID passenger) {
        return ask(() -> CreateTrains.carriesUnloaded(train, passenger), false);
    }

    /** Takes someone off an unloaded part of the train. Null if they aren't there. */
    @Nullable
    static CompoundTag takeUnloaded(UUID train, UUID passenger) {
        return ask(() -> CreateTrains.takeUnloaded(train, passenger), null);
    }

    static boolean isCarriage(@Nullable Entity vehicle) {
        return vehicle != null && ask(() -> CreateTrains.isCarriage(vehicle), false);
    }

    static boolean isSeat(@Nullable Entity vehicle) {
        return vehicle != null && ask(() -> CreateTrains.isSeat(vehicle), false);
    }

    static boolean isFreeSeat(ServerLevel level, BlockPos pos) {
        return ask(() -> CreateTrains.isFreeSeat(level, pos), false);
    }

    /** The free seat nearest to {@code center} that isn't already spoken for. */
    @Nullable
    static BlockPos findSeat(ServerLevel level, BlockPos center, int radius, Collection<BlockPos> taken) {
        return ask(() -> CreateTrains.findSeat(level, center, radius, taken), null);
    }

    static void sit(ServerLevel level, BlockPos seat, Mob mob) {
        ask(() -> {
            CreateTrains.sit(level, seat, mob);
            return true;
        }, false);
    }
}
