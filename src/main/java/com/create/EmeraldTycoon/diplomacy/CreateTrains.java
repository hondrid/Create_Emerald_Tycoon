package com.create.EmeraldTycoon.diplomacy;

import com.simibubi.create.Create;
import com.simibubi.create.content.contraptions.actors.seat.SeatBlock;
import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import com.simibubi.create.content.trains.entity.Carriage;
import com.simibubi.create.content.trains.entity.CarriageContraption;
import com.simibubi.create.content.trains.entity.CarriageContraptionEntity;
import com.simibubi.create.content.trains.entity.Train;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.schedule.ScheduleEntry;
import com.simibubi.create.content.trains.schedule.destination.DestinationInstruction;
import com.simibubi.create.content.trains.station.GlobalStation;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** The only class that refers to Create. Use it through {@link Trains}. */
final class CreateTrains {
    /**
     * A carriage outside loaded chunks keeps itself and its passengers as data in these two fields. Create has
     * no accessor for them.
     */
    private static final Field UNLOADED_PASSENGERS = field("serialisedPassengers");
    private static final Field UNLOADED_CARRIAGE = field("serialisedEntity");

    private static final long DISTANCE_CACHE_NANOS = 60_000_000_000L;

    private record Measured(double distance, long time) {}

    /** The screen asks every other second, and measuring a big network takes a while. */
    private static final Map<List<Trains.Station>, Measured> DISTANCES = new HashMap<>();

    private CreateTrains() {}

    private static Field field(String name) {
        try {
            Field field = Carriage.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new LinkageError("Carriage." + name, e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, CompoundTag> unloadedPassengers(Carriage carriage) {
        try {
            return (Map<Integer, CompoundTag>) UNLOADED_PASSENGERS.get(carriage);
        } catch (IllegalAccessException e) {
            throw new LinkageError("Carriage.serialisedPassengers", e);
        }
    }

    private static CompoundTag unloadedCarriage(Carriage carriage) {
        try {
            return (CompoundTag) UNLOADED_CARRIAGE.get(carriage);
        } catch (IllegalAccessException e) {
            throw new LinkageError("Carriage.serialisedEntity", e);
        }
    }

    // ------------------------------------------------------------------ stations and schedules

    static List<Trains.Station> stations() {
        List<Trains.Station> out = new ArrayList<>();
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            for (GlobalStation station : graph.getPoints(EdgePointType.STATION)) {
                if (inOverworld(station)) {
                    out.add(new Trains.Station(station.getBlockEntityPos().immutable(), station.name, graph.id));
                }
            }
        }
        return out;
    }

    private static boolean inOverworld(GlobalStation station) {
        return station.getBlockEntityPos() != null && Level.OVERWORLD.equals(station.getBlockEntityDimension());
    }

    private static boolean isNear(GlobalStation station, BlockPos place) {
        return inOverworld(station)
                && Trip.flatDistance(station.getBlockEntityPos(), place) <= Trains.SAME_STOP;
    }

    static List<Trains.Service> services(BlockPos from, BlockPos to) {
        List<Trains.Service> out = new ArrayList<>();
        for (Train train : Create.RAILWAYS.trains.values()) {
            if (!serves(train, from, to)) continue;
            int seats = 0;
            int free = 0;
            for (Carriage carriage : train.carriages) {
                Seats found = seats(carriage);
                seats += found.total();
                free += found.free().size();
            }
            if (seats > 0) {
                out.add(new Trains.Service(train.id, train.name.getString(), seats, free));
            }
        }
        out.sort(Comparator.comparingInt((Trains.Service s) -> -s.seats()).thenComparing(Trains.Service::name));
        return out;
    }

    /** True when the train is running a schedule that stops at both places. */
    private static boolean serves(Train train, BlockPos from, BlockPos to) {
        if (train.invalid || train.derailed || train.graph == null
                || train.runtime.getSchedule() == null || train.runtime.paused) {
            return false;
        }
        boolean stopsFrom = false;
        boolean stopsTo = false;
        for (ScheduleEntry entry : train.runtime.getSchedule().entries) {
            if (!(entry.instruction instanceof DestinationInstruction stop)) continue;
            Pattern name = pattern(stop.getFilter());
            for (GlobalStation station : train.graph.getPoints(EdgePointType.STATION)) {
                if (!name.matcher(station.name).matches()) continue;
                stopsFrom |= isNear(station, from);
                stopsTo |= isNear(station, to);
            }
        }
        return stopsFrom && stopsTo;
    }

    static double trackDistance(Trains.Station from, Trains.Station to, double otherwise) {
        long now = System.nanoTime();
        DISTANCES.values().removeIf(measured -> now - measured.time() > DISTANCE_CACHE_NANOS);
        return DISTANCES.computeIfAbsent(List.of(from, to),
                pair -> new Measured(measure(from, to, otherwise), now)).distance();
    }

    /** Shortest way through the track network, or {@code otherwise} if there is none. */
    private static double measure(Trains.Station from, Trains.Station to, double otherwise) {
        TrackGraph graph = Create.RAILWAYS.trackNetworks.get(from.network());
        GlobalStation start = graph != null ? stationAt(graph, from.pos()) : null;
        GlobalStation end = graph != null ? stationAt(graph, to.pos()) : null;
        TrackEdge startEdge = start != null ? edgeOf(graph, start) : null;
        TrackEdge endEdge = end != null ? edgeOf(graph, end) : null;
        if (startEdge == null || endEdge == null) return otherwise;

        // A station's position is measured from the first node of its edge
        double best = Double.MAX_VALUE;
        if (startEdge.node1 == endEdge.node1 && startEdge.node2 == endEdge.node2) {
            best = Math.abs(start.position - end.position);
        } else if (startEdge.node1 == endEdge.node2 && startEdge.node2 == endEdge.node1) {
            best = Math.abs(startEdge.getLength() - start.position - end.position);
        }

        record Reached(TrackNode node, double distance) {}
        PriorityQueue<Reached> queue = new PriorityQueue<>(Comparator.comparingDouble(Reached::distance));
        queue.add(new Reached(startEdge.node1, start.position));
        queue.add(new Reached(startEdge.node2, startEdge.getLength() - start.position));
        Set<TrackNode> done = new HashSet<>();
        while (!queue.isEmpty()) {
            Reached next = queue.poll();
            if (next.distance() >= best) break;
            if (!done.add(next.node())) continue;
            if (next.node() == endEdge.node1) {
                best = Math.min(best, next.distance() + end.position);
            }
            if (next.node() == endEdge.node2) {
                best = Math.min(best, next.distance() + endEdge.getLength() - end.position);
            }
            graph.getConnectionsFrom(next.node()).forEach((node, edge) -> {
                if (!done.contains(node)) queue.add(new Reached(node, next.distance() + edge.getLength()));
            });
        }
        return best < Double.MAX_VALUE ? best : otherwise;
    }

    @Nullable
    private static GlobalStation stationAt(TrackGraph graph, BlockPos pos) {
        for (GlobalStation station : graph.getPoints(EdgePointType.STATION)) {
            if (inOverworld(station) && station.getBlockEntityPos().equals(pos)) return station;
        }
        return null;
    }

    @Nullable
    private static TrackEdge edgeOf(TrackGraph graph, GlobalStation station) {
        TrackNode first = graph.locateNode(station.edgeLocation.getFirst());
        TrackNode second = graph.locateNode(station.edgeLocation.getSecond());
        return first != null && second != null ? graph.getConnectionsFrom(first).get(second) : null;
    }

    /** Schedules may use * in station names. */
    private static Pattern pattern(String filter) {
        StringBuilder regex = new StringBuilder();
        String[] parts = filter.split("\\*", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) regex.append(".*");
            regex.append(Pattern.quote(parts[i]));
        }
        return Pattern.compile(regex.toString());
    }

    @Nullable
    static UUID boardingAt(@Nullable UUID wanted, BlockPos from, BlockPos to) {
        Train only = wanted != null ? Create.RAILWAYS.trains.get(wanted) : null;
        for (Train train : only != null ? List.of(only) : List.copyOf(Create.RAILWAYS.trains.values())) {
            if (!isStoppedAt(train.id, from) || !serves(train, from, to)) continue;
            for (Carriage carriage : train.carriages) {
                if (!seats(carriage).free().isEmpty()) return train.id;
            }
        }
        return null;
    }

    static boolean isStoppedAt(UUID trainId, BlockPos place) {
        Train train = Create.RAILWAYS.trains.get(trainId);
        GlobalStation station = train != null ? train.getCurrentStation() : null;
        return station != null && isNear(station, place);
    }

    // ------------------------------------------------------------------ seats on trains

    private record Seats(int total, List<Integer> free) {}

    /** Passenger seats of a carriage, loaded or not. A seat facing train controls is left for a driver. */
    private static Seats seats(Carriage carriage) {
        List<BlockPos> seats = new ArrayList<>();
        Set<BlockPos> drivers = new HashSet<>();
        Set<Integer> taken = new HashSet<>(unloadedPassengers(carriage).keySet());

        CarriageContraptionEntity entity = carriage.anyAvailableEntity();
        if (entity != null) {
            if (entity.getContraption() instanceof CarriageContraption contraption) {
                seats.addAll(contraption.getSeats());
                drivers.addAll(contraption.conductorSeats.keySet());
                taken.addAll(contraption.getSeatMapping().values());
            }
        } else {
            CompoundTag contraption = unloadedCarriage(carriage).getCompound("Contraption");
            readPositions(contraption.getList("Seats", Tag.TAG_COMPOUND), seats);
            readPositions(contraption.getList("ConductorSeats", Tag.TAG_COMPOUND), drivers);
        }

        int total = 0;
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < seats.size(); i++) {
            if (drivers.contains(seats.get(i))) continue;
            total++;
            if (!taken.contains(i)) free.add(i);
        }
        return new Seats(total, free);
    }

    private static void readPositions(ListTag list, Collection<BlockPos> out) {
        for (int i = 0; i < list.size(); i++) {
            // Keep the place in the list even if unreadable: seats are known by their index
            out.add(NbtUtils.readBlockPos(list.getCompound(i), "Pos").orElse(BlockPos.ZERO));
        }
    }

    static boolean board(UUID trainId, Mob mob) {
        Train train = Create.RAILWAYS.trains.get(trainId);
        if (train == null) return false;
        for (Carriage carriage : train.carriages) {
            CarriageContraptionEntity entity = carriage.anyAvailableEntity();
            if (entity == null || !entity.isAlive() || entity.level() != mob.level()) continue;
            List<Integer> free = seats(carriage).free();
            if (free.isEmpty()) continue;
            entity.addSittingPassenger(mob, free.get(0));
            return mob.getVehicle() == entity;
        }
        return false;
    }

    static boolean boardUnloaded(UUID trainId, CompoundTag passenger) {
        Train train = Create.RAILWAYS.trains.get(trainId);
        if (train == null) return false;
        for (Carriage carriage : train.carriages) {
            if (carriage.anyAvailableEntity() != null) continue;
            List<Integer> free = seats(carriage).free();
            if (free.isEmpty()) continue;
            unloadedPassengers(carriage).put(free.get(0), passenger);
            return true;
        }
        return false;
    }

    static boolean hasUnloadedSeat(UUID trainId) {
        Train train = Create.RAILWAYS.trains.get(trainId);
        return train != null && train.carriages.stream()
                .anyMatch(c -> c.anyAvailableEntity() == null && !seats(c).free().isEmpty());
    }

    static boolean carriesUnloaded(UUID trainId, UUID passenger) {
        Train train = Create.RAILWAYS.trains.get(trainId);
        return train != null && train.carriages.stream()
                .anyMatch(c -> unloadedPassengers(c).values().stream().anyMatch(tag -> isPassenger(tag, passenger)));
    }

    @Nullable
    static CompoundTag takeUnloaded(UUID trainId, UUID passenger) {
        Train train = Create.RAILWAYS.trains.get(trainId);
        if (train == null) return null;
        for (Carriage carriage : train.carriages) {
            Map<Integer, CompoundTag> passengers = unloadedPassengers(carriage);
            for (Map.Entry<Integer, CompoundTag> entry : passengers.entrySet()) {
                if (isPassenger(entry.getValue(), passenger)) {
                    CompoundTag tag = entry.getValue();
                    passengers.remove(entry.getKey());
                    return tag;
                }
            }
        }
        return null;
    }

    private static boolean isPassenger(CompoundTag tag, UUID id) {
        return tag.hasUUID("UUID") && tag.getUUID("UUID").equals(id);
    }

    static boolean isCarriage(Entity vehicle) {
        return vehicle instanceof CarriageContraptionEntity;
    }

    // ------------------------------------------------------------------ seats on platforms

    static boolean isSeat(Entity vehicle) {
        return vehicle instanceof SeatEntity;
    }

    static boolean isFreeSeat(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos) && level.getBlockState(pos).getBlock() instanceof SeatBlock
                && !SeatBlock.isSeatOccupied(level, pos);
    }

    @Nullable
    static BlockPos findSeat(ServerLevel level, BlockPos center, int radius, Collection<BlockPos> taken) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, -4, -radius),
                center.offset(radius, 6, radius))) {
            double distance = pos.distSqr(center);
            if (distance < bestDistance && isFreeSeat(level, pos) && !taken.contains(pos)) {
                best = pos.immutable();
                bestDistance = distance;
            }
        }
        return best;
    }

    static void sit(ServerLevel level, BlockPos seat, Mob mob) {
        SeatBlock.sitDown(level, seat, mob);
    }
}
