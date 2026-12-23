package com.create.EmeraldTycoon.diplomacy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Finds an easy way between two places: A* over a coarse grid and along any {@link Roads}, then straightened out
 * where it goes over open land. Knows nothing of Minecraft beyond {@link Terrain}.
 */
final class RouteSearch {
    private static final int MIN_STEP = 32;
    /** Long trips use a coarser grid, so the search stays about the same size. */
    private static final int MAX_CELLS_ACROSS = 160;
    private static final int MIN_MARGIN = 12;

    private static final double RIVER_CROSSING = 2.0;
    private static final double STEEPNESS = 5.0;
    /** Climbs at least this steep are mostly cliffs. */
    private static final double CLIFF = 0.6;
    private static final double CLIFF_EFFORT = 8.0;
    /** How much harder a straightened stretch may be than the one it replaces. */
    private static final double STRAIGHTEN_TOLERANCE = 1.03;
    private static final int STRAIGHTEN_REACH = 48;
    /** Effort of going along a road or bridge, next to 1 for easy ground, so that roads are worth a detour. */
    private static final double ROAD_EFFORT = 0.7;
    /** Getting on or off a road costs a little, or routes would hop on and off all the time. */
    private static final double ROAD_CHANGE = 4.0;
    /** How far apart to look for water between a road and the land around it. */
    private static final double SAMPLE = 8.0;
    private static final double WADING_EFFORT = 6.0;
    /** A start, stop or end on a road joins it from up to this far away. */
    private static final double ROAD_REACH = 24.0;

    private RouteSearch() {}

    /**
     * @param height top of the solid ground, under any water
     * @param effort extra effort of walking here; 0 is easy ground, 1 is twice as hard
     */
    record Ground(int height, double effort, boolean water) {}

    interface Terrain {
        Ground at(int x, int z);

        /** A quick check for rivers too narrow to show up at the grid points. */
        boolean isWater(int x, int z);
    }

    record Point(int x, int y, int z) {}

    /** {@code road} is true for a point on a road or bridge, where the height is certain. */
    record Turn(Point point, boolean road) {}

    /**
     * The turns between start and end, both left out. {@code water} and {@code road} are roughly how many blocks
     * of the way are through water and along roads.
     */
    record Way(List<Turn> turns, int water, int road) {}

    /** Somewhere a route can go: a grid cell or a {@link Roads.Node}. */
    interface Spot {}

    private record Cell(int i, int j) implements Spot {}

    private record Open(Spot spot, double cost, double estimate) {}

    /** Returns null if cancelled. */
    static Way find(Terrain terrain, Roads roads, int startX, int startZ, int endX, int endZ,
                    BooleanSupplier cancelled) {
        return new Search(terrain, roads, startX, startZ, endX, endZ, cancelled).run();
    }

    private static final class Search {
        private final Terrain terrain;
        private final Roads roads;
        private final BooleanSupplier cancelled;
        private final int startX, startZ, endX, endZ;
        private final int step;
        private final Cell start = new Cell(0, 0);
        private final Cell goal;
        private final Map<Cell, Ground> known = new HashMap<>();

        Search(Terrain terrain, Roads roads, int startX, int startZ, int endX, int endZ, BooleanSupplier cancelled) {
            this.terrain = terrain;
            this.roads = roads;
            this.cancelled = cancelled;
            this.startX = startX;
            this.startZ = startZ;
            this.endX = endX;
            this.endZ = endZ;
            int across = Math.max(Math.abs(endX - startX), Math.abs(endZ - startZ));
            this.step = Math.max(MIN_STEP, (int) Math.ceil(across / (double) MAX_CELLS_ACROSS / 16.0) * 16);
            this.goal = new Cell(Math.round((endX - startX) / (float) step), Math.round((endZ - startZ) / (float) step));
        }

        Way run() {
            List<Spot> spots = search();
            if (spots == null) return null;
            List<Spot> corners = straighten(spots);
            if (corners == null) return null;

            List<Turn> turns = new ArrayList<>();
            for (Spot spot : corners.subList(1, Math.max(1, corners.size() - 1))) {
                turns.add(new Turn(new Point(x(spot), height(spot), z(spot)), spot instanceof Roads.Node));
            }
            double water = 0.0;
            double road = 0.0;
            for (int i = 1; i < corners.size(); i++) {
                Spot a = corners.get(i - 1);
                Spot b = corners.get(i);
                if (isRoad(a, b)) road += distance(a, b);
                else water += waterBetween(a, b);
            }
            return new Way(turns, (int) water, (int) road);
        }

        // ---- places

        private int x(Spot spot) {
            if (spot instanceof Roads.Node node) return node.x;
            Cell cell = (Cell) spot;
            return cell.equals(goal) ? endX : startX + cell.i() * step;
        }

        private int z(Spot spot) {
            if (spot instanceof Roads.Node node) return node.z;
            Cell cell = (Cell) spot;
            return cell.equals(goal) ? endZ : startZ + cell.j() * step;
        }

        private int height(Spot spot) {
            return spot instanceof Roads.Node node ? node.y : ground((Cell) spot).height();
        }

        private Ground ground(Cell cell) {
            return known.computeIfAbsent(cell, c -> terrain.at(x(c), z(c)));
        }

        private Cell cellAt(Spot spot) {
            return spot instanceof Cell cell ? cell : new Cell(Math.round((x(spot) - startX) / (float) step),
                    Math.round((z(spot) - startZ) / (float) step));
        }

        private double distance(Spot a, Spot b) {
            return Math.hypot(x(b) - x(a), z(b) - z(a));
        }

        private static boolean isRoad(Spot a, Spot b) {
            return a instanceof Roads.Node && b instanceof Roads.Node;
        }

        // ---- searching

        private List<Spot> search() {
            if (start.equals(goal)) return List.of(start);
            int margin = Math.max(MIN_MARGIN, Math.max(Math.abs(goal.i()), Math.abs(goal.j())) / 3);
            int minI = Math.min(0, goal.i()) - margin, maxI = Math.max(0, goal.i()) + margin;
            int minJ = Math.min(0, goal.j()) - margin, maxJ = Math.max(0, goal.j()) + margin;

            // Which roads can be stepped onto from which cells
            Map<Cell, List<Roads.Node>> entrances = new HashMap<>();
            for (Roads.Node node : roads.nodes) {
                if (!node.open) continue;
                for (Cell cell : cellsAround(node)) {
                    entrances.computeIfAbsent(cell, c -> new ArrayList<>()).add(node);
                }
            }
            Map<Roads.Node, Double> fromStart = ends(start);
            Map<Roads.Node, Double> toGoal = ends(goal);
            // The estimate must never be more than the real effort
            double least = roads.nodes.isEmpty() ? 1.0 : ROAD_EFFORT;

            Map<Spot, Double> best = new HashMap<>();
            Map<Spot, Spot> cameFrom = new HashMap<>();
            Set<Spot> done = new HashSet<>();
            PriorityQueue<Open> open = new PriorityQueue<>(Comparator.comparingDouble(Open::estimate));
            best.put(start, 0.0);
            open.add(new Open(start, 0.0, distance(start, goal) * least));
            while (!open.isEmpty()) {
                if (cancelled.getAsBoolean()) return null;
                Open next = open.poll();
                Spot spot = next.spot();
                if (spot.equals(goal)) break;
                if (!done.add(spot)) continue;

                Map<Spot, Double> onward = new HashMap<>();
                if (spot instanceof Roads.Node node) {
                    node.links.forEach((other, length) -> onward.put(other, length * ROAD_EFFORT));
                    if (node.open) {
                        for (Cell cell : cellsAround(node)) {
                            if (isInside(cell, minI, maxI, minJ, maxJ)) onward.put(cell, joinEffort(node, cell));
                        }
                    }
                    if (toGoal.containsKey(node)) onward.merge(goal, toGoal.get(node), Math::min);
                } else {
                    Cell cell = (Cell) spot;
                    for (int di = -1; di <= 1; di++) {
                        for (int dj = -1; dj <= 1; dj++) {
                            Cell to = new Cell(cell.i() + di, cell.j() + dj);
                            if (!done.contains(to) && isInside(to, minI, maxI, minJ, maxJ)) {
                                onward.put(to, effort(cell, to));
                            }
                        }
                    }
                    for (Roads.Node node : entrances.getOrDefault(cell, List.of())) {
                        onward.put(node, joinEffort(node, cell));
                    }
                    if (cell.equals(start)) fromStart.forEach((node, effort) -> onward.merge(node, effort, Math::min));
                }
                onward.forEach((to, effort) -> {
                    double cost = next.cost() + effort;
                    if (!done.contains(to) && cost < best.getOrDefault(to, Double.MAX_VALUE)) {
                        best.put(to, cost);
                        cameFrom.put(to, spot);
                        open.add(new Open(to, cost, cost + distance(to, goal) * least));
                    }
                });
            }

            // Nothing is ever fully blocked, so the goal is always reached
            List<Spot> spots = new ArrayList<>();
            for (Spot spot = goal; spot != null; spot = cameFrom.get(spot)) {
                spots.add(spot);
            }
            Collections.reverse(spots);
            return spots;
        }

        private static boolean isInside(Cell cell, int minI, int maxI, int minJ, int maxJ) {
            return cell.i() >= minI && cell.i() <= maxI && cell.j() >= minJ && cell.j() <= maxJ;
        }

        /** The four corners of the grid square a road node is in. */
        private List<Cell> cellsAround(Roads.Node node) {
            int i = Math.floorDiv(node.x - startX, step);
            int j = Math.floorDiv(node.z - startZ, step);
            return List.of(new Cell(i, j), new Cell(i + 1, j), new Cell(i, j + 1), new Cell(i + 1, j + 1));
        }

        /** Roads that the start or goal can be reached from directly, because it is on or right beside them. */
        private Map<Roads.Node, Double> ends(Cell end) {
            Map<Roads.Node, Double> out = new HashMap<>();
            for (Roads.Node node : roads.near(x(end), z(end), ROAD_REACH)) {
                if (node.x == x(end) && node.z == z(end)) out.put(node, 0.0);
                else if (roads.covers(x(end), z(end))) out.put(node, distance(end, node));
                else if (node.open) out.put(node, joinEffort(node, end));
            }
            return out;
        }

        // ---- effort

        private double effort(Spot a, Spot b) {
            if (a instanceof Cell from && b instanceof Cell to) return effort(from, to);
            if (isRoad(a, b)) return distance(a, b) * ROAD_EFFORT;
            return a instanceof Roads.Node node ? joinEffort(node, (Cell) b) : joinEffort((Roads.Node) b, (Cell) a);
        }

        /** Effort of going between two neighbouring cells. Never less than the distance. */
        private double effort(Cell a, Cell b) {
            Ground from = ground(a);
            Ground to = ground(b);
            double length = distance(a, b);
            double factor = 1.0 + (from.effort() + to.effort()) / 2.0;
            if (!from.water() && !to.water()) {
                factor += slope(from.height(), to.height(), length);
                if (terrain.isWater((x(a) + x(b)) / 2, (z(a) + z(b)) / 2)) factor += RIVER_CROSSING;
            }
            return length * factor;
        }

        /** Effort of going between a road and a cell near it, which may turn out to be across the river. */
        private double joinEffort(Roads.Node node, Cell cell) {
            Ground ground = ground(cell);
            double length = distance(node, cell);
            double factor = 1.0 + ground.effort() / 2.0 + WADING_EFFORT * waterShare(node, cell);
            if (!ground.water()) factor += slope(node.y, ground.height(), length);
            return ROAD_CHANGE + length * factor;
        }

        private static double slope(int from, int to, double length) {
            if (length < 1.0) return 0.0;
            double grade = Math.abs(to - from) / length;
            return grade * STEEPNESS + (grade >= CLIFF ? CLIFF_EFFORT : 0.0);
        }

        /** How much of a straight line is water, looked at closely. */
        private double waterShare(Spot a, Spot b) {
            int count = Math.max(1, (int) Math.ceil(distance(a, b) / SAMPLE));
            int wet = 0;
            for (int k = 0; k < count; k++) {
                double part = (k + 0.5) / count;
                int x = (int) Math.floor(x(a) + (x(b) - x(a)) * part);
                int z = (int) Math.floor(z(a) + (z(b) - z(a)) * part);
                if (terrain.isWater(x, z) && !roads.covers(x, z)) wet++;
            }
            return wet / (double) count;
        }

        // ---- straightening

        /** The grid cells a straight line passes, about one per step. */
        private List<Cell> line(Spot from, Spot to) {
            Cell a = cellAt(from);
            Cell b = cellAt(to);
            int count = Math.max(Math.abs(b.i() - a.i()), Math.abs(b.j() - a.j()));
            List<Cell> cells = new ArrayList<>();
            for (int k = 0; k <= count; k++) {
                float part = count == 0 ? 0.0F : k / (float) count;
                cells.add(new Cell(Math.round(a.i() + (b.i() - a.i()) * part),
                        Math.round(a.j() + (b.j() - a.j()) * part)));
            }
            return cells;
        }

        /** Effort of a straight line, judged by the grid cells it passes. */
        private double lineEffort(Spot a, Spot b) {
            // Near a road the grid is too coarse to tell which side of the river something is on
            if (!(a instanceof Cell && b instanceof Cell) && waterShare(a, b) > 0.0) return Double.MAX_VALUE;
            List<Cell> cells = line(a, b);
            double stepped = 0.0;
            double effort = 0.0;
            for (int k = 1; k < cells.size(); k++) {
                stepped += distance(cells.get(k - 1), cells.get(k));
                effort += effort(cells.get(k - 1), cells.get(k));
            }
            // The cells zigzag around the line, so scale back to its real length
            return stepped > 0.0 ? effort * distance(a, b) / stepped : distance(a, b);
        }

        private double waterBetween(Spot a, Spot b) {
            if (!(a instanceof Cell && b instanceof Cell)) return distance(a, b) * waterShare(a, b);
            List<Cell> cells = line(a, b);
            long wet = cells.stream().filter(cell -> ground(cell).water()).count();
            return distance(a, b) * wet / cells.size();
        }

        /**
         * Leaves out turns that make no real difference, so the party doesn't zigzag along the grid. Roads are
         * followed point by point.
         */
        private List<Spot> straighten(List<Spot> spots) {
            double[] total = new double[spots.size()];
            for (int k = 1; k < spots.size(); k++) {
                total[k] = total[k - 1] + effort(spots.get(k - 1), spots.get(k));
            }
            List<Spot> out = new ArrayList<>();
            out.add(spots.get(0));
            int at = 0;
            while (at < spots.size() - 1) {
                int furthest = at + 1;
                for (int k = at + 2; k < spots.size() && k <= at + STRAIGHTEN_REACH; k++) {
                    if (spots.get(k - 1) instanceof Roads.Node) break;
                    if (cancelled.getAsBoolean()) return null;
                    if (lineEffort(spots.get(at), spots.get(k)) <= (total[k] - total[at]) * STRAIGHTEN_TOLERANCE) {
                        furthest = k;
                    }
                }
                at = furthest;
                out.add(spots.get(at));
            }
            return out;
        }
    }
}
