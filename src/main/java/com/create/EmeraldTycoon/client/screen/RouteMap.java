package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.diplomacy.MapArea;
import com.create.EmeraldTycoon.diplomacy.MapTile;
import com.create.EmeraldTycoon.diplomacy.Trip;
import com.create.EmeraldTycoon.network.DiplomacyMapRequestPayload;
import com.create.EmeraldTycoon.network.DiplomacyMapTilePayload;
import com.create.EmeraldTycoon.network.DiplomacySendPayload;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The map in the route step: drag to move, scroll to zoom, click to change the route. It edits the list of
 * stops it is given and calls {@code changed} afterwards.
 */
final class RouteMap {
    private static final int MAX_TEXTURES = 200;
    private static final int MAX_REQUESTS = 4;
    /** Ask again if a tile hasn't come after this long. */
    private static final long REQUEST_TIMEOUT_MILLIS = 8000L;
    private static final int GRAB = 5;
    /** Moving the mouse further than this makes a click a drag. */
    private static final double CLICK_SLACK = 3.0;

    private static final int EMPTY = 0xFF1B1F24;
    private static final int OUTLINE = 0xC0101010;
    private static final int ROUTE = 0xFFFFFFFF;
    private static final int STALE_ROUTE = 0xFFA0A0A0;
    private static final int HOME = 0xFF3CCB7F;
    private static final int TARGET = 0xFFFFC83D;
    private static final int VILLAGE = 0xFF59C7E8;
    private static final int WAYPOINT = 0xFFFFFFFF;
    private static final int STOP = 0xFFF2663C;
    private static final int PLAYER = 0xFFFFF04D;

    record Place(BlockPos pos, String name) {}

    /** What to show. {@code line} is the route from end to end; {@code settled} is false while it is out of date. */
    record View(UUID trip, Place home, Place target, List<Place> villages, List<Place> waypoints,
                List<BlockPos> line, boolean settled) {}

    private final List<BlockPos> stops;
    private final Runnable changed;

    private final Map<MapTile.Key, ResourceLocation> textures = new LinkedHashMap<>(16, 0.75F, true);
    private final Map<MapTile.Key, Long> requested = new HashMap<>();

    @Nullable
    private View view;
    @Nullable
    private MapArea area;
    private int x, y, w, h;
    private double centerX, centerZ;
    private int level = 4;
    @Nullable
    private UUID fittedTo;

    // the mouse button being held down on the map
    private boolean pressed = false;
    private boolean dragging = false;
    private double pressX, pressY;
    @Nullable
    private BlockPos heldPin;

    RouteMap(List<BlockPos> stops, Runnable changed) {
        this.stops = stops;
        this.changed = changed;
    }

    void close() {
        textures.values().forEach(texture -> Minecraft.getInstance().getTextureManager().release(texture));
        textures.clear();
        requested.clear();
        pressed = false;
    }

    // ------------------------------------------------------------------ view

    private int blocksPerPixel() {
        return 1 << level;
    }

    // Both snap to whole map pixels, so that tiles line up exactly
    private int screenX(double blockX) {
        return x + w / 2 + Mth.floor(blockX / blocksPerPixel()) - Mth.floor(centerX / blocksPerPixel());
    }

    private int screenY(double blockZ) {
        return y + h / 2 + Mth.floor(blockZ / blocksPerPixel()) - Mth.floor(centerZ / blocksPerPixel());
    }

    private int blockX(double mouseX) {
        return Mth.floor((Mth.floor(mouseX) - x - w / 2 + Mth.floor(centerX / blocksPerPixel()) + 0.5) * blocksPerPixel());
    }

    private int blockZ(double mouseY) {
        return Mth.floor((Mth.floor(mouseY) - y - h / 2 + Mth.floor(centerZ / blocksPerPixel()) + 0.5) * blocksPerPixel());
    }

    boolean contains(double mouseX, double mouseY) {
        return view != null && mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    /** Shows the whole route. */
    void fit() {
        if (view == null) return;
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos pos : view.line()) {
            minX = Math.min(minX, pos.getX());
            maxX = Math.max(maxX, pos.getX());
            minZ = Math.min(minZ, pos.getZ());
            maxZ = Math.max(maxZ, pos.getZ());
        }
        centerX = (minX + (double) maxX) / 2.0;
        centerZ = (minZ + (double) maxZ) / 2.0;
        level = MapTile.MIN_LEVEL;
        while (level < MapTile.MAX_LEVEL && ((maxX - minX) / blocksPerPixel() > w - 40
                || (maxZ - minZ) / blocksPerPixel() > h - 40)) {
            level++;
        }
    }

    /** Zooms around a point on the screen. */
    void zoom(int steps, double aroundX, double aroundY) {
        int next = Mth.clamp(level + steps, MapTile.MIN_LEVEL, MapTile.MAX_LEVEL);
        if (next == level) return;
        double keepX = blockX(aroundX);
        double keepZ = blockZ(aroundY);
        level = next;
        centerX = keepX - (aroundX - x - w / 2.0) * blocksPerPixel();
        centerZ = keepZ - (aroundY - y - h / 2.0) * blocksPerPixel();
        keepInside();
    }

    void zoom(int steps) {
        zoom(steps, x + w / 2.0, y + h / 2.0);
    }

    private void keepInside() {
        if (area == null) return;
        centerX = Mth.clamp(centerX, area.minX(), area.maxX());
        centerZ = Mth.clamp(centerZ, area.minZ(), area.maxZ());
    }

    // ------------------------------------------------------------------ drawing

    /** Draws the map and returns the tooltip for whatever is under the mouse, if anything. */
    @Nullable
    List<Component> render(GuiGraphics g, Font font, int x, int y, int w, int h, View view,
                           List<DiplomacyMapTilePayload> arrived, int mouseX, int mouseY) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
        this.view = view;
        this.area = MapArea.between(view.home().pos(), view.target().pos());
        if (!view.trip().equals(fittedTo)) {
            fittedTo = view.trip();
            fit();
        }
        arrived.forEach(this::upload);
        arrived.clear();

        g.enableScissor(x, y, x + w, y + h);
        g.fill(x, y, x + w, y + h, EMPTY);
        drawTiles(g);
        drawLine(g, 2, OUTLINE);
        drawLine(g, 1, view.settled() ? ROUTE : STALE_ROUTE);
        drawPlaces(g, font);
        boolean over = contains(mouseX, mouseY);
        if (over) {
            label(g, font, x + 2, y + h - 11, "x " + blockX(mouseX) + ", z " + blockZ(mouseY));
        }
        String scale = blocksPerPixel() * 40 + " blocks";
        int scaleX = x + w - 44;
        label(g, font, scaleX + 40 - font.width(scale), y + h - 14, scale);
        g.fill(scaleX, y + h - 4, scaleX + 40, y + h - 2, ROUTE);
        g.disableScissor();
        g.renderOutline(x, y, w, h, PanelText.BORDER);
        return over && !dragging ? describe(mouseX, mouseY) : null;
    }

    private static void label(GuiGraphics g, Font font, int x, int y, String text) {
        g.fill(x - 1, y - 1, x + font.width(text) + 1, y + 9, 0xA0101010);
        g.drawString(font, text, x, y, PanelText.TEXT, false);
    }

    private void upload(DiplomacyMapTilePayload tile) {
        requested.remove(tile.tile());
        if (textures.containsKey(tile.tile())) return;
        DynamicTexture texture = new DynamicTexture(MapTile.SIZE, MapTile.SIZE, false);
        NativeImage image = texture.getPixels();
        if (image == null) return;
        for (int pz = 0; pz < MapTile.SIZE; pz++) {
            for (int px = 0; px < MapTile.SIZE; px++) {
                int rgb = MapTile.color(tile.pixels()[pz * MapTile.SIZE + px]);
                // The image wants its colours as alpha, blue, green, red
                image.setPixelRGBA(px, pz, 0xFF000000 | (rgb & 0xFF) << 16 | rgb & 0xFF00 | rgb >> 16 & 0xFF);
            }
        }
        texture.upload();
        textures.put(tile.tile(), Minecraft.getInstance().getTextureManager()
                .register("emeraldtycoon_map", texture));
        if (textures.size() > MAX_TEXTURES) {
            MapTile.Key oldest = textures.keySet().iterator().next();
            Minecraft.getInstance().getTextureManager().release(textures.remove(oldest));
        }
    }

    private void drawTiles(GuiGraphics g) {
        // While zooming in, stretch what is already there until the sharper tiles arrive
        textures.keySet().stream()
                .filter(key -> key.level() > level)
                .sorted(Comparator.comparingInt((MapTile.Key key) -> -key.level()))
                .toList()
                .forEach(key -> drawTile(g, key));

        int blocks = MapTile.SIZE * blocksPerPixel();
        int fromX = Math.floorDiv(blockX(x), blocks), toX = Math.floorDiv(blockX(x + w - 1), blocks);
        int fromZ = Math.floorDiv(blockZ(y), blocks), toZ = Math.floorDiv(blockZ(y + h - 1), blocks);
        List<MapTile.Key> missing = new ArrayList<>();
        for (int tx = fromX; tx <= toX; tx++) {
            for (int tz = fromZ; tz <= toZ; tz++) {
                MapTile.Key key = new MapTile.Key(level, tx, tz);
                if (textures.containsKey(key)) {
                    drawTile(g, key);
                } else if (area != null && area.touches(key)) {
                    missing.add(key);
                }
            }
        }

        long now = System.currentTimeMillis();
        requested.values().removeIf(time -> now - time > REQUEST_TIMEOUT_MILLIS);
        missing.removeIf(requested::containsKey);
        missing.sort(Comparator.comparingDouble(key ->
                Math.hypot(key.minX() + blocks / 2.0 - centerX, key.minZ() + blocks / 2.0 - centerZ)));
        for (MapTile.Key key : missing) {
            if (requested.size() >= MAX_REQUESTS) break;
            requested.put(key, now);
            PacketDistributor.sendToServer(new DiplomacyMapRequestPayload(key));
        }
    }

    private void drawTile(GuiGraphics g, MapTile.Key key) {
        int size = MapTile.SIZE << (key.level() - level);
        int left = screenX(key.minX());
        int top = screenY(key.minZ());
        if (left >= x + w || top >= y + h || left + size <= x || top + size <= y) return;
        g.blit(textures.get(key), left, top, size, size, 0.0F, 0.0F, MapTile.SIZE, MapTile.SIZE,
                MapTile.SIZE, MapTile.SIZE);
    }

    private void drawLine(GuiGraphics g, int radius, int color) {
        List<BlockPos> line = view.line();
        for (int i = 1; i < line.size(); i++) {
            double fromX = screenX(line.get(i - 1).getX()), fromY = screenY(line.get(i - 1).getZ());
            double dx = screenX(line.get(i).getX()) - fromX, dy = screenY(line.get(i).getZ()) - fromY;
            // Only the part that can be seen: zoomed in, a stretch can be thousands of pixels long
            double[] part = {0.0, 1.0};
            if (!clip(-dx, fromX - x + radius, part) || !clip(dx, x + w + radius - fromX, part)
                    || !clip(-dy, fromY - y + radius, part) || !clip(dy, y + h + radius - fromY, part)) {
                continue;
            }
            int steps = Math.max(1, (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dy)) * (part[1] - part[0])));
            for (int k = 0; k <= steps; k++) {
                double at = part[0] + (part[1] - part[0]) * k / steps;
                int px = (int) Math.round(fromX + dx * at);
                int py = (int) Math.round(fromY + dy * at);
                g.fill(px - radius + 1, py - radius + 1, px + radius, py + radius, color);
            }
        }
    }

    /** One side of Liang-Barsky line clipping. */
    static boolean clip(double p, double q, double[] part) {
        if (p == 0.0) return q >= 0.0;
        double at = q / p;
        if (p < 0.0) part[0] = Math.max(part[0], at);
        else part[1] = Math.min(part[1], at);
        return part[0] <= part[1];
    }

    private void drawPlaces(GuiGraphics g, Font font) {
        view.villages().forEach(place -> marker(g, place.pos(), VILLAGE, 2));
        for (Place place : view.waypoints()) {
            if (!stops.contains(place.pos())) marker(g, place.pos(), WAYPOINT, 1);
        }
        marker(g, view.home().pos(), HOME, 3);
        marker(g, view.target().pos(), TARGET, 3);
        for (int i = 0; i < stops.size(); i++) {
            BlockPos stop = stops.get(i);
            marker(g, stop, STOP, 2);
            g.drawString(font, Integer.toString(i + 1), screenX(stop.getX()) + 5, screenY(stop.getZ()) - 8,
                    PanelText.TEXT, true);
        }
        if (Minecraft.getInstance().player != null) {
            marker(g, Minecraft.getInstance().player.blockPosition(), PLAYER, 1);
        }
    }

    private void marker(GuiGraphics g, BlockPos pos, int color, int radius) {
        int px = screenX(pos.getX());
        int py = screenY(pos.getZ());
        g.fill(px - radius - 1, py - radius - 1, px + radius + 2, py + radius + 2, OUTLINE);
        g.fill(px - radius, py - radius, px + radius + 1, py + radius + 1, color);
    }

    // ------------------------------------------------------------------ what is under the mouse

    private boolean isNear(BlockPos pos, double mouseX, double mouseY) {
        return Math.abs(screenX(pos.getX()) - mouseX) <= GRAB && Math.abs(screenY(pos.getZ()) - mouseY) <= GRAB;
    }

    @Nullable
    private BlockPos stopAt(double mouseX, double mouseY) {
        for (BlockPos stop : stops) {
            if (isNear(stop, mouseX, mouseY)) return stop;
        }
        return null;
    }

    @Nullable
    private static Place placeOf(List<Place> places, BlockPos pos) {
        for (Place place : places) {
            if (place.pos().equals(pos)) return place;
        }
        return null;
    }

    @Nullable
    private Place placeAt(List<Place> places, double mouseX, double mouseY) {
        for (Place place : places) {
            if (isNear(place.pos(), mouseX, mouseY)) return place;
        }
        return null;
    }

    @Nullable
    private List<Component> describe(int mouseX, int mouseY) {
        BlockPos stop = stopAt(mouseX, mouseY);
        if (stop != null) {
            Place waypoint = placeOf(view.waypoints(), stop);
            return List.of(Component.literal(waypoint != null ? waypoint.name() : "Map pin"),
                    hint(waypoint != null ? "Click to leave it out" : "Drag to move, click to remove"));
        }
        Place place = placeAt(view.waypoints(), mouseX, mouseY);
        if (place != null) return List.of(Component.literal(place.name()), hint("Click to pass by here"));
        for (Place village : List.of(view.home(), view.target())) {
            if (isNear(village.pos(), mouseX, mouseY)) return List.of(Component.literal(village.name()));
        }
        place = placeAt(view.villages(), mouseX, mouseY);
        return place != null ? List.of(Component.literal(place.name())) : null;
    }

    private static Component hint(String text) {
        return Component.literal(text).withStyle(ChatFormatting.GRAY);
    }

    // ------------------------------------------------------------------ mouse

    void press(double mouseX, double mouseY) {
        pressed = true;
        dragging = false;
        pressX = mouseX;
        pressY = mouseY;
        BlockPos stop = stopAt(mouseX, mouseY);
        heldPin = stop != null && Trip.isPin(stop) ? stop : null;
    }

    boolean isPressed() {
        return pressed;
    }

    void drag(double mouseX, double mouseY, double moveX, double moveY) {
        if (!dragging && Math.hypot(mouseX - pressX, mouseY - pressY) > CLICK_SLACK) {
            dragging = true;
            moveX = mouseX - pressX;
            moveY = mouseY - pressY;
        }
        if (!dragging) return;
        if (heldPin == null) {
            centerX -= moveX * blocksPerPixel();
            centerZ -= moveY * blocksPerPixel();
            keepInside();
            return;
        }
        BlockPos moved = pinAt(mouseX, mouseY);
        int index = stops.indexOf(heldPin);
        if (moved != null && index >= 0 && !stops.contains(moved)) {
            stops.set(index, moved);
            heldPin = moved;
        }
    }

    void release(double mouseX, double mouseY) {
        if (!pressed) return;
        pressed = false;
        if (!dragging) {
            click(mouseX, mouseY);
        } else if (heldPin != null) {
            changed.run(); // only now, so that it isn't worked out for every step along the way
        }
        dragging = false;
        heldPin = null;
    }

    private void click(double mouseX, double mouseY) {
        if (view == null) return;
        BlockPos stop = stopAt(mouseX, mouseY);
        if (stop != null) {
            stops.remove(stop);
            changed.run();
            return;
        }
        Place waypoint = placeAt(view.waypoints(), mouseX, mouseY);
        BlockPos added = waypoint != null ? waypoint.pos() : pinAt(mouseX, mouseY);
        if (added != null && !stops.contains(added) && stops.size() < DiplomacySendPayload.MAX_ROUTE_POINTS) {
            stops.add(bestIndex(added), added);
            changed.run();
        }
    }

    @Nullable
    private BlockPos pinAt(double mouseX, double mouseY) {
        int blockX = blockX(mouseX);
        int blockZ = blockZ(mouseY);
        return area != null && area.contains(blockX, blockZ) ? Trip.pin(blockX, blockZ) : null;
    }

    /** Where in the order a new stop makes the trip longer by the least. */
    private int bestIndex(BlockPos added) {
        List<BlockPos> path = new ArrayList<>();
        path.add(view.home().pos());
        path.addAll(stops);
        path.add(view.target().pos());
        int best = 0;
        double least = Double.MAX_VALUE;
        for (int i = 0; i + 1 < path.size(); i++) {
            double extra = Trip.flatDistance(path.get(i), added) + Trip.flatDistance(added, path.get(i + 1))
                    - Trip.flatDistance(path.get(i), path.get(i + 1));
            if (extra < least) {
                least = extra;
                best = i;
            }
        }
        return best;
    }
}
