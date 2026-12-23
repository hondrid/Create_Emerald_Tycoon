package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Works out walking routes in the background, from what {@link Land} and {@link Roads} know. */
@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class RoutePlanner {
    private static final int MAX_REMEMBERED = 64;
    /** A route is worked out again after roads or waypoints have changed, but not more often than this. */
    private static final long REFRESH_NANOS = 10_000_000_000L;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Emerald Tycoon route planner");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    /** Only touched on the server thread. */
    private static final Map<Request, Job> JOBS = new LinkedHashMap<>(16, 0.75F, true);
    private static final Map<UUID, Request> LATEST = new HashMap<>();

    private RoutePlanner() {}

    /** {@code stops} are waypoints the route has to pass, in order. */
    record Request(BlockPos from, BlockPos to, List<BlockPos> stops) {}

    /**
     * @param points the whole route, stops included, without its two ends
     * @param found  the points in open country; their height is only a guess
     * @param roads  the points on roads and bridges, or at waypoints that are part of one
     * @param road   how many blocks of the way are along roads
     */
    record Plan(List<BlockPos> points, Set<BlockPos> found, Set<BlockPos> roads, int length, int water, int road) {}

    private static final class Job {
        volatile boolean cancelled = false;
        @Nullable
        volatile Plan plan;
        final int version;
        final long started = System.nanoTime();
        /** Takes over once it is ready. */
        @Nullable
        Job newer;

        Job(int version) {
            this.version = version;
        }

        void cancel() {
            cancelled = true;
            if (newer != null) newer.cancel();
        }
    }

    /** The route if it is known, or null while it is being worked out. */
    @Nullable
    static Plan ask(UUID player, ServerLevel level, Request request) {
        Request previous = LATEST.put(player, request);
        if (previous != null && !previous.equals(request) && !LATEST.containsValue(previous)) {
            Job old = JOBS.get(previous);
            if (old != null && old.plan == null) {
                old.cancel();
                JOBS.remove(previous);
            }
        }
        Set<BlockPos> waypoints = Set.copyOf(Markers.get(level).waypoints(level).keySet());
        int version = Survey.of(level.getServer()).roadVersion() * 31 + waypoints.hashCode();
        Job job = JOBS.get(request);
        if (job == null) {
            job = start(level, request, waypoints, version);
            JOBS.put(request, job);
            if (JOBS.size() > MAX_REMEMBERED) {
                Request oldest = JOBS.keySet().iterator().next();
                JOBS.remove(oldest).cancel();
            }
        } else if (job.newer != null && job.newer.plan != null) {
            job = job.newer;
            JOBS.put(request, job);
        } else if (job.plan != null && job.newer == null && job.version != version
                && System.nanoTime() - job.started > REFRESH_NANOS) {
            job.newer = start(level, request, waypoints, version);
        }
        return job.plan;
    }

    private static Job start(ServerLevel level, Request request, Set<BlockPos> waypoints, int version) {
        Job job = new Job(version);
        Land land = new Land(level);
        WORKER.execute(() -> work(job, land, waypoints, request));
        return job;
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        JOBS.values().forEach(Job::cancel);
        JOBS.clear();
        LATEST.clear();
    }

    private static void work(Job job, Land land, Set<BlockPos> waypoints, Request request) {
        if (job.cancelled) return;
        try {
            job.plan = plan(job, land, waypoints, request);
        } catch (RuntimeException | LinkageError error) {
            // E.g. an unusual world generator. Straight lines still get them there
            EmeraldTycoonMain.LOGGER.error("Could not work out a route; using a direct one", error);
            job.plan = new Plan(request.stops(), Set.of(), Set.of(), length(request, request.stops()), 0, 0);
        }
    }

    @Nullable
    private static Plan plan(Job job, Land land, Set<BlockPos> waypoints, Request request) {
        MapArea area = MapArea.between(request.from(), request.to());
        for (BlockPos stop : request.stops()) {
            area = area.including(stop);
        }
        List<RouteSearch.Point> placed = waypoints.stream()
                .map(pos -> new RouteSearch.Point(pos.getX(), pos.getY(), pos.getZ())).toList();
        Roads network = Roads.build(land.survey(), land, placed, area.minX(), area.minZ(), area.maxX(), area.maxZ(),
                () -> job.cancelled);
        if (network == null) return null;

        List<BlockPos> targets = new ArrayList<>(request.stops());
        targets.add(request.to());
        List<BlockPos> points = new ArrayList<>();
        Set<BlockPos> found = new HashSet<>();
        Set<BlockPos> roads = new HashSet<>();
        int water = 0;
        int road = 0;
        BlockPos at = request.from();
        for (BlockPos target : targets) {
            RouteSearch.Way way = RouteSearch.find(land, network, at.getX(), at.getZ(), target.getX(), target.getZ(),
                    () -> job.cancelled);
            if (way == null) return null;
            for (RouteSearch.Turn turn : way.turns()) {
                BlockPos pos = new BlockPos(turn.point().x(), turn.point().y(), turn.point().z());
                if (pos.equals(at) || pos.equals(target)) continue; // a stop that is part of a road itself
                points.add(pos);
                (turn.road() ? roads : found).add(pos);
            }
            water += way.water();
            road += way.road();
            points.add(target);
            at = target;
        }
        points.remove(points.size() - 1); // the destination itself
        request.stops().forEach(found::remove);
        request.stops().forEach(roads::remove);
        return new Plan(List.copyOf(points), Set.copyOf(found), Set.copyOf(roads), length(request, points), water, road);
    }

    private static int length(Request request, List<BlockPos> points) {
        List<BlockPos> path = new ArrayList<>();
        path.add(request.from());
        path.addAll(points);
        path.add(request.to());
        return (int) Trip.pathLength(path);
    }
}
