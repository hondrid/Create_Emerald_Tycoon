package com.create.EmeraldTycoon.diplomacy;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The part of a train trip between the two stations: waiting on the platform, riding, and getting off. Trains
 * keep running in unloaded chunks, so villagers can board, ride and get off there too, as data.
 */
final class TrainTravel {
    private static final int CHECK_INTERVAL = 10;
    private static final int PLACE_INTERVAL = 20;
    private static final int SNAPSHOT_INTERVAL = 100;
    private static final int SEAT_SEARCH_INTERVAL = 60;
    /** Seats this far from the station block are part of its waiting area. */
    private static final int SEAT_RADIUS = 12;
    /** Anyone this close to the station can board. */
    private static final double WAITING_DISTANCE = 20.0;
    private static final double STANDING_DISTANCE = 6.0;
    /** If a seat still hasn't been reached after this long, the villager is put on it. */
    private static final int SEAT_PATIENCE = 400;
    private static final int MISSING_LIMIT = 200;

    private TrainTravel() {}

    /** True while {@link #drive} is responsible for this member. */
    static boolean handles(Trip trip, Trip.Member member) {
        return member.train != null || trip.byTrain && trip.isOnTheMove() && !member.crossed;
    }

    static void drive(ServerLevel level, TripSavedData data, Trip trip, Trip.Member member, int tick) {
        if (member.train != null) {
            ride(level, data, trip, member, tick);
            return;
        }
        BlockPos station = trip.boardingStation();
        Entity entity = level.getEntity(member.id);
        boolean check = tick % CHECK_INTERVAL == 0;

        if (member.stored) {
            if (entity != null) {
                entity.discard(); // outdated copy
            } else if (check && !TravelManager.dropIfUnknown(data, trip, member)
                    && !boardUnloaded(data, trip, member, station)
                    && tick % PLACE_INTERVAL == 0 && TravelManager.isReady(level, station)) {
                TravelManager.place(level, member, station, trip.members.indexOf(member));
                data.setDirty();
            }
            return;
        }

        if (!(entity instanceof Mob mob) || !mob.isAlive()) {
            TravelManager.noteMissing(data, member);
            return;
        }
        member.missingTicks = 0;

        double distance = TravelManager.horizontalDistance(mob, station);
        boolean waiting = distance <= WAITING_DISTANCE;
        if (!waiting && !level.isPositionEntityTicking(mob.blockPosition())) {
            TravelManager.store(level, data, trip, member, mob);
            return;
        }
        if (check && waiting && board(level, data, trip, member, mob, station)) {
            return;
        }

        mob.setPortalCooldown();
        waitForTrain(level, trip, member, mob, station, distance, tick);
        if (tick % SNAPSHOT_INTERVAL == 0) {
            member.refresh(mob);
            data.setDirty();
        }
    }

    // ------------------------------------------------------------------ on the platform

    private static void waitForTrain(ServerLevel level, Trip trip, Trip.Member member, Mob mob, BlockPos station,
                                     double distance, int tick) {
        if (mob.isPassenger()) {
            if (distance <= WAITING_DISTANCE && Trains.isSeat(mob.getVehicle())) return; // comfortably seated
            mob.stopRiding();
        }
        if (member.seat != null && !Trains.isFreeSeat(level, member.seat)) {
            member.seat = null;
        }
        int index = trip.members.indexOf(member);
        if (member.seat == null && distance <= WAITING_DISTANCE && (tick + index * 7) % SEAT_SEARCH_INTERVAL == 0) {
            List<BlockPos> taken = trip.members.stream().map(m -> m.seat).filter(Objects::nonNull).toList();
            member.seat = Trains.findSeat(level, station, SEAT_RADIUS, taken);
            member.seatTicks = 0;
        }

        if (member.seat != null) {
            if (member.seat.distSqr(mob.blockPosition()) <= 4.0 || ++member.seatTicks > SEAT_PATIENCE) {
                mob.getNavigation().stop();
                mob.setNoAi(false);
                Trains.sit(level, member.seat, mob);
                member.seat = null;
            } else {
                TravelManager.walk(level, member, mob, member.seat, tick);
            }
        } else if (distance > STANDING_DISTANCE) {
            TravelManager.walk(level, member, mob, station, tick);
        } else {
            TravelManager.hold(mob);
        }
    }

    private static boolean board(ServerLevel level, TripSavedData data, Trip trip, Trip.Member member, Mob mob,
                                 BlockPos station) {
        UUID train = Trains.boardingAt(trip.trainId, station, trip.alightingStation());
        if (train == null) return false;
        if (mob.isSleeping()) mob.stopSleeping();
        mob.setNoAi(false);
        member.train = train; // before boarding, or the mount check would refuse it
        if (Trains.board(train, mob)) {
            member.seat = null;
            member.waypoint = null;
            member.refresh(mob);
            data.setDirty();
            return true;
        }
        member.train = null;
        if (Trains.hasUnloadedSeat(train)) {
            // The free carriage is past the edge of the loaded area: get on as data next time round
            TravelManager.store(level, data, trip, member, mob);
            return true;
        }
        return false;
    }

    private static boolean boardUnloaded(TripSavedData data, Trip trip, Trip.Member member, BlockPos station) {
        UUID train = Trains.boardingAt(trip.trainId, station, trip.alightingStation());
        if (train == null) return false;
        CompoundTag passenger = member.snapshot.copy();
        Travellers.setGeneration(passenger, member.generation);
        if (!Trains.boardUnloaded(train, passenger)) return false;
        member.train = train;
        member.stored = false; // the train looks after them now
        member.missingTicks = 0;
        data.setDirty();
        return true;
    }

    // ------------------------------------------------------------------ on the train

    private static void ride(ServerLevel level, TripSavedData data, Trip trip, Trip.Member member, int tick) {
        Entity entity = level.getEntity(member.id);
        if (!trip.isOnTheMove()) {
            // Out of time: the rest of the trip goes on without the train
            getOff(level, data, trip, member, entity, false);
            return;
        }
        if (tick % CHECK_INTERVAL != 0) return;

        if (entity != null) {
            if (!Trains.isCarriage(entity.getVehicle())) {
                member.train = null; // the train was taken apart, or someone took their seat
                data.setDirty();
                return;
            }
        } else if (!Trains.carriesUnloaded(member.train, member.id)) {
            member.missingTicks += CHECK_INTERVAL;
            if (member.missingTicks > MISSING_LIMIT) {
                keepAsData(data, member, member.snapshot);
            }
            return;
        }
        member.missingTicks = 0;
        if (Trains.isStoppedAt(member.train, trip.alightingStation())) {
            getOff(level, data, trip, member, entity, true);
        }
    }

    private static void getOff(ServerLevel level, TripSavedData data, Trip trip, Trip.Member member, Entity entity,
                               boolean arrived) {
        if (entity instanceof Mob mob) {
            mob.stopRiding();
            BlockPos station = trip.alightingStation();
            if (arrived && level.isLoaded(station)) {
                BlockPos spot = TravelManager.findSpot(level, mob, station, trip.members.indexOf(member));
                mob.teleportTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5);
                mob.resetFallDistance();
            }
            member.train = null;
            member.refresh(mob);
        } else {
            CompoundTag taken = Trains.takeUnloaded(member.train, member.id);
            keepAsData(data, member, taken != null ? taken : member.snapshot);
        }
        member.crossed = arrived;
        data.setDirty();
    }

    private static void keepAsData(TripSavedData data, Trip.Member member, CompoundTag snapshot) {
        member.snapshot = snapshot;
        member.stored = true;
        member.generation++;
        member.train = null;
        member.missingTicks = 0;
        data.setDirty();
    }
}
