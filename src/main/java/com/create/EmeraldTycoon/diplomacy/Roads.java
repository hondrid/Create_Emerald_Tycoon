package com.create.EmeraldTycoon.diplomacy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Roads, bridges and rows of waypoints as a network that {@link RouteSearch} can travel along. Each connected
 * piece of road within a chunk becomes one node, so nodes are close enough together to walk from one to the next.
 */
final class Roads {
    /** The most two neighbouring survey cells may differ in height, which allows for stairs. */
    private static final int MAX_STEP = 2;
    /** Waypoints this close together count as joined, even where nothing can be seen from above. */
    private static final double WAYPOINT_LINK = 24.0;
    private static final int WAYPOINT_LINK_HEIGHT = 12;
    /** A waypoint further than this below or above the land can't be walked to straight from it. */
    private static final int WAYPOINT_SURFACE = 4;
    /** Anything smaller is more likely a doorstep than a road. */
    private static final int MIN_CELLS = 3;
    private static final int BUCKET = 32;

    private static final int PER_CHUNK = SurveyCell.PER_CHUNK;

    static final Roads NONE = new Roads(null, List.of());

    static final class Node implements RouteSearch.Spot {
        final int x, y, z;
        /** Whether it can be stepped onto from the land beside it. */
        boolean open;
        /** Neighbouring nodes and how far away they are. */
        final Map<Node, Double> links = new HashMap<>();
        private int cells;

        Node(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }

        private void link(Node other) {
            if (other == this) return;
            double length = Math.hypot(other.x - x, other.z - z);
            links.put(other, length);
            other.links.put(this, length);
        }
    }

    private final SurveyCell.Reader survey;
    final List<Node> nodes;
    private final Map<Long, List<Node>> buckets = new HashMap<>();

    private Roads(SurveyCell.Reader survey, List<Node> nodes) {
        this.survey = survey;
        this.nodes = nodes;
        for (Node node : nodes) {
            buckets.computeIfAbsent(key(Math.floorDiv(node.x, BUCKET), Math.floorDiv(node.z, BUCKET)),
                    k -> new ArrayList<>()).add(node);
        }
    }

    private static long key(int a, int b) {
        return (long) a << 32 | b & 0xFFFFFFFFL;
    }

    /** True if there is a road or bridge at this very spot. */
    boolean covers(int x, int z) {
        return survey != null
                && SurveyCell.isRoad(survey.cell(Math.floorDiv(x, SurveyCell.SIZE), Math.floorDiv(z, SurveyCell.SIZE)));
    }

    List<Node> near(int x, int z, double distance) {
        int reach = (int) Math.ceil(distance / BUCKET);
        int bucketX = Math.floorDiv(x, BUCKET), bucketZ = Math.floorDiv(z, BUCKET);
        List<Node> out = new ArrayList<>();
        for (int i = bucketX - reach; i <= bucketX + reach; i++) {
            for (int j = bucketZ - reach; j <= bucketZ + reach; j++) {
                for (Node node : buckets.getOrDefault(key(i, j), List.of())) {
                    if (Math.hypot(node.x - x, node.z - z) <= distance) out.add(node);
                }
            }
        }
        return out;
    }

    /** Finds the network in an area, given in blocks. Returns null if cancelled. */
    static Roads build(SurveyCell.Reader survey, RouteSearch.Terrain land, List<RouteSearch.Point> waypoints,
                       int minX, int minZ, int maxX, int maxZ, BooleanSupplier cancelled) {
        Map<Long, Node[]> chunks = new HashMap<>();
        List<Node> found = new ArrayList<>();
        for (int cx = Math.floorDiv(minX, 16); cx <= Math.floorDiv(maxX, 16); cx++) {
            if (cancelled.getAsBoolean()) return null;
            for (int cz = Math.floorDiv(minZ, 16); cz <= Math.floorDiv(maxZ, 16); cz++) {
                if (survey.hasRoads(cx, cz)) {
                    chunks.put(key(cx, cz), readChunk(survey, cx, cz, found));
                }
            }
        }
        chunks.forEach((key, owners) -> join(survey, chunks, (int) (key >> 32), key.intValue(), owners));
        found.removeIf(node -> node.links.isEmpty() && node.cells < MIN_CELLS);

        // Waypoints can carry a road on through places that can't be seen from above, such as tunnels
        Roads seen = new Roads(survey, found);
        List<Node> placed = new ArrayList<>();
        for (RouteSearch.Point waypoint : waypoints) {
            if (waypoint.x() < minX || waypoint.x() > maxX || waypoint.z() < minZ || waypoint.z() > maxZ) continue;
            Node node = new Node(waypoint.x(), waypoint.y(), waypoint.z());
            RouteSearch.Ground ground = land.at(node.x, node.z);
            node.open = !ground.water() && Math.abs(ground.height() - node.y) <= WAYPOINT_SURFACE;
            for (Node other : seen.near(node.x, node.z, WAYPOINT_LINK)) {
                if (Math.abs(other.y - node.y) <= WAYPOINT_SURFACE) node.link(other);
            }
            for (Node other : placed) {
                if (Math.hypot(other.x - node.x, other.z - node.z) <= WAYPOINT_LINK
                        && Math.abs(other.y - node.y) <= WAYPOINT_LINK_HEIGHT) {
                    node.link(other);
                }
            }
            placed.add(node);
        }
        placed.addAll(found);
        return new Roads(survey, placed);
    }

    /** Splits the road cells of a chunk into connected pieces. Returns the piece each cell belongs to. */
    private static Node[] readChunk(SurveyCell.Reader survey, int chunkX, int chunkZ, List<Node> out) {
        short[] cells = new short[PER_CHUNK * PER_CHUNK];
        for (int i = 0; i < cells.length; i++) {
            cells[i] = survey.cell(chunkX * PER_CHUNK + i % PER_CHUNK, chunkZ * PER_CHUNK + i / PER_CHUNK);
        }
        Node[] owners = new Node[cells.length];
        for (int first = 0; first < cells.length; first++) {
            if (owners[first] != null || !SurveyCell.isRoad(cells[first])) continue;
            boolean[] taken = new boolean[cells.length];
            List<Integer> piece = new ArrayList<>(List.of(first));
            taken[first] = true;
            for (int k = 0; k < piece.size(); k++) {
                int at = piece.get(k);
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int nx = at % PER_CHUNK + dx, nz = at / PER_CHUNK + dz;
                        if (nx < 0 || nz < 0 || nx >= PER_CHUNK || nz >= PER_CHUNK) continue;
                        int next = nz * PER_CHUNK + nx;
                        if (!taken[next] && SurveyCell.isRoad(cells[next]) && isLevel(cells[at], cells[next])) {
                            taken[next] = true;
                            piece.add(next);
                        }
                    }
                }
            }

            // The cell nearest to the middle of the piece stands for all of it, so the node is on the road itself
            double middleX = piece.stream().mapToInt(at -> at % PER_CHUNK).average().orElse(0.0);
            double middleZ = piece.stream().mapToInt(at -> at / PER_CHUNK).average().orElse(0.0);
            int best = first;
            double bestDistance = Double.MAX_VALUE;
            for (int at : piece) {
                double distance = Math.hypot(at % PER_CHUNK - middleX, at / PER_CHUNK - middleZ);
                if (distance < bestDistance) {
                    best = at;
                    bestDistance = distance;
                }
            }
            Node node = new Node(chunkX * 16 + best % PER_CHUNK * SurveyCell.SIZE,
                    SurveyCell.height(cells[best]), chunkZ * 16 + best / PER_CHUNK * SurveyCell.SIZE);
            node.cells = piece.size();
            for (int at : piece) {
                owners[at] = node;
            }
            out.add(node);
        }
        return owners;
    }

    private static boolean isLevel(short a, short b) {
        return Math.abs(SurveyCell.height(a) - SurveyCell.height(b)) <= MAX_STEP;
    }

    /** Links the pieces of a chunk to those in the chunks around it, and finds out where the land meets them. */
    private static void join(SurveyCell.Reader survey, Map<Long, Node[]> chunks, int chunkX, int chunkZ,
                             Node[] owners) {
        for (int i = 0; i < owners.length; i++) {
            Node node = owners[i];
            if (node == null) continue;
            int cellX = chunkX * PER_CHUNK + i % PER_CHUNK;
            int cellZ = chunkZ * PER_CHUNK + i / PER_CHUNK;
            short cell = survey.cell(cellX, cellZ);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int nx = cellX + dx, nz = cellZ + dz;
                    short next = survey.cell(nx, nz);
                    if (!isLevel(cell, next)) continue;
                    if (SurveyCell.isRoad(next)) {
                        Node[] others = chunks.get(key(Math.floorDiv(nx, PER_CHUNK), Math.floorDiv(nz, PER_CHUNK)));
                        Node other = others == null ? null
                                : others[Math.floorMod(nz, PER_CHUNK) * PER_CHUNK + Math.floorMod(nx, PER_CHUNK)];
                        if (other != null) node.link(other);
                    } else if (SurveyCell.surface(next) == SurveyCell.Surface.GROUND) {
                        node.open = true;
                    }
                }
            }
        }
    }
}
