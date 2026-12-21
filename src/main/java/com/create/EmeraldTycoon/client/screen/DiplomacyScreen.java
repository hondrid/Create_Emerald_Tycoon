package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.ItemKey;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.network.DiplomacyActionPayload;
import com.create.EmeraldTycoon.network.DiplomacySendPayload;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.Animal;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.Candidate;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.Destination;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.StockLine;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.TripLine;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Diplomacy screen with a Caravan and an Immigration tab. Each tab has an overview and a short
 * step-by-step order: destination, party, then (caravans only) cargo and shopping list, then review.
 */
public class DiplomacyScreen extends AbstractContainerScreen<DiplomacyMenu> {

    private enum Tab {
        CARAVAN("Caravan"),
        IMMIGRATION("Immigration");

        final String label;

        Tab(String label) {
            this.label = label;
        }
    }

    private enum Step {
        OVERVIEW(""),
        DESTINATION("Choose a destination"),
        PARTY("Who is going?"),
        CARGO("What are they taking?"),
        SHOPPING("What should they buy?"),
        REVIEW("Check and send");

        final String title;

        Step(String title) {
            this.title = title;
        }
    }

    private static final List<Step> CARAVAN_STEPS =
            List.of(Step.DESTINATION, Step.PARTY, Step.CARGO, Step.SHOPPING, Step.REVIEW);
    private static final List<Step> MIGRATION_STEPS = List.of(Step.DESTINATION, Step.PARTY, Step.REVIEW);

    private static final int PANEL_BG = 0xEE121417;
    private static final int PANEL_BORDER = 0xFF2E8B57;
    private static final int SELECTED = 0x663CCB7F;
    private static final int HOVER = 0x223CCB7F;
    private static final int SLOT = 18;
    private static final int GRID_COLS = 13;
    private static final int ROW = 11;

    /** A clickable area, rebuilt every frame. */
    private record Spot(int x, int y, int w, int h, java.util.function.IntConsumer onClick) {}

    private final Inventory playerInventory;
    private final List<Spot> spots = new ArrayList<>();

    private Tab tab = Tab.CARAVAN;
    private Step step = Step.OVERVIEW;
    private int refreshTicks = 0;
    private int seenDepartures = 0;
    private int scroll = 0;
    private int sideScroll = 0;

    // the order being put together
    private UUID destination = DiplomacyActionPayload.NONE;
    private final Set<UUID> villagers = new LinkedHashSet<>();
    private final Set<UUID> animals = new LinkedHashSet<>();
    private final Map<ItemKey, Integer> cargo = new LinkedHashMap<>();
    private final Map<ItemKey, Integer> wants = new LinkedHashMap<>();
    private int emeralds = 0;

    @Nullable
    private List<Component> tooltip;
    private int mouseX, mouseY;

    public DiplomacyScreen(DiplomacyMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.playerInventory = inventory;
        this.imageWidth = 256;
        this.imageHeight = 244;
    }

    // ------------------------------------------------------------------ state

    private List<Step> steps() {
        return tab == Tab.CARAVAN ? CARAVAN_STEPS : MIGRATION_STEPS;
    }

    private void goTo(Step next) {
        step = next;
        scroll = 0;
        sideScroll = 0;
    }

    private void resetOrder() {
        destination = DiplomacyActionPayload.NONE;
        villagers.clear();
        animals.clear();
        cargo.clear();
        wants.clear();
        emeralds = 0;
    }

    private void refresh() {
        refreshTicks = 0;
        PacketDistributor.sendToServer(new DiplomacyActionPayload(DiplomacyActionPayload.Action.REFRESH, destination));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (menu.getDepartures() > seenDepartures) {
            seenDepartures = menu.getDepartures();
            resetOrder();
            goTo(Step.OVERVIEW);
        }
        if (++refreshTicks >= 40) {
            refresh();
        }
    }

    @Nullable
    private Destination chosenDestination(DiplomacySyncPayload data) {
        for (Destination d : data.destinations()) {
            if (d.villageId().equals(destination)) return d;
        }
        return null;
    }

    /** Drops picks that are no longer possible, e.g. a villager who wandered out of range. */
    private void prune(DiplomacySyncPayload data) {
        villagers.removeIf(id -> data.villagers().stream().noneMatch(v -> v.id().equals(id)));
        animals.removeIf(id -> data.animals().stream().noneMatch(a -> a.id().equals(id) && a.problem().isEmpty()));
        emeralds = (int) Math.min(emeralds, data.bank() / 9L);
    }

    /** Why the current step can't be left yet, or an empty string. */
    private String blocker(DiplomacySyncPayload data) {
        return switch (step) {
            case DESTINATION -> chosenDestination(data) == null ? "Pick a village" : "";
            case PARTY -> {
                int minimum = tab == Tab.CARAVAN ? data.minCaravanVillagers() : 1;
                if (villagers.size() < minimum) yield "Need " + minimum + "+ villagers";
                if (villagers.size() >= data.villagers().size()) yield "Leave one at home";
                yield animals.isEmpty() ? "Need a pack animal" : "";
            }
            case CARGO -> cargo.isEmpty() && emeralds == 0 ? "Take goods or emeralds" : "";
            default -> "";
        };
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        this.mouseX = mouseX;
        this.mouseY = mouseY;
        this.spots.clear();
        this.tooltip = null;

        int x = leftPos, y = topPos;
        g.fill(x, y, x + imageWidth, y + imageHeight, PANEL_BG);
        g.renderOutline(x, y, imageWidth, imageHeight, PANEL_BORDER);

        for (Tab t : Tab.values()) {
            button(g, x + 8 + t.ordinal() * 82, y + 17, 80, t.label, t != tab, () -> {
                tab = t;
                resetOrder();
                goTo(Step.OVERVIEW);
            });
        }

        DiplomacySyncPayload data = menu.getData();
        if (data == null) {
            g.drawString(font, "Loading...", x + 8, y + 40, PanelText.MUTED, false);
            return;
        }
        prune(data);

        g.drawString(font, step == Step.OVERVIEW ? data.villageName() : step.title, x + 8, y + 36,
                PanelText.ACCENT, false);
        String bank = "Bank " + GeneralMarketMenu.formatFragments(data.bank());
        g.drawString(font, bank, x + imageWidth - 8 - font.width(bank), y + 36, PanelText.MUTED, false);

        int cx = x + 8, cy = y + 48;
        switch (step) {
            case OVERVIEW -> drawOverview(g, data, cx, cy);
            case DESTINATION -> drawDestinations(g, data, cx, cy);
            case PARTY -> drawParty(g, data, cx, cy);
            case CARGO -> drawCargo(g, data, cx, cy);
            case SHOPPING -> drawShopping(g, data, cx, cy);
            case REVIEW -> drawReview(g, data, cx, cy);
        }

        if (step != Step.OVERVIEW) {
            drawNavigation(g, data, x, y + 214);
        }
        if (!data.status().isEmpty()) {
            g.drawString(font, PanelText.fit(font, data.status(), imageWidth - 16), x + 8, y + 232,
                    PanelText.MUTED, false);
            if (over(x + 8, y + 231, imageWidth - 16, 10) && font.width(data.status()) > imageWidth - 16) {
                tooltip = List.of(Component.literal(data.status()));
            }
        }
    }

    private void drawNavigation(GuiGraphics g, DiplomacySyncPayload data, int x, int y) {
        List<Step> order = steps();
        int index = order.indexOf(step);
        button(g, x + 8, y, 50, index == 0 ? "Cancel" : "Back", true, () -> {
            if (index == 0) {
                resetOrder();
                goTo(Step.OVERVIEW);
            } else {
                goTo(order.get(index - 1));
            }
        });
        String blocker = blocker(data);
        boolean last = step == Step.REVIEW;
        button(g, x + imageWidth - 58, y, 50, last ? "Send" : "Next", blocker.isEmpty(), () -> {
            if (last) {
                send(data);
            } else {
                goTo(order.get(index + 1));
                refresh();
            }
        });
        if (!blocker.isEmpty()) {
            g.drawString(font, blocker, x + (imageWidth - font.width(blocker)) / 2, y + 3, PanelText.WARN, false);
        }
    }

    private void drawOverview(GuiGraphics g, DiplomacySyncPayload data, int x, int y) {
        boolean caravan = tab == Tab.CARAVAN;
        Map<String, Integer> kinds = new LinkedHashMap<>();
        int ready = 0;
        for (Animal a : data.animals()) {
            kinds.merge(a.name(), 1, Integer::sum);
            if (a.problem().isEmpty()) ready++;
        }
        List<String> parts = new ArrayList<>();
        kinds.forEach((name, count) -> parts.add(count + "x " + name));
        String animalLine = "Pack animals: " + (parts.isEmpty() ? "none"
                : String.join(", ", parts) + " (" + ready + " ready)");
        g.drawString(font, PanelText.fit(font, animalLine, 240), x, y, PanelText.TEXT, false);
        g.drawString(font, "Villagers at home: " + data.villagers().size(), x, y + ROW, PanelText.TEXT, false);

        int minimum = caravan ? data.minCaravanVillagers() + 1 : 2;
        String reason = data.destinations().isEmpty() ? "No other village has a General Market."
                : ready == 0 ? "Needs a horse, mule or other pack animal."
                : data.villagers().size() < minimum ? "Needs at least " + minimum + " villagers." : "";
        button(g, x, y + 2 * ROW + 2, 90, caravan ? "New caravan" : "New migration", reason.isEmpty(), () -> {
            resetOrder();
            goTo(Step.DESTINATION);
        });
        if (!reason.isEmpty()) {
            g.drawString(font, PanelText.fit(font, reason, 240), x, y + 3 * ROW + 7, PanelText.WARN, false);
        }

        int rowY = y + 4 * ROW + 10;
        List<TripLine> mine = data.trips().stream().filter(t -> t.caravan() == caravan).toList();
        g.drawString(font, "In progress", x, rowY, PanelText.ACCENT, false);
        rowY += ROW;
        if (mine.isEmpty()) {
            g.drawString(font, "Nobody is away.", x, rowY, PanelText.MUTED, false);
            rowY += ROW;
        }
        scroll = Mth.clamp(scroll, 0, Math.max(0, mine.size() - 3));
        for (TripLine t : mine.subList(scroll, Math.min(mine.size(), scroll + 3))) {
            g.drawString(font, PanelText.fit(font, t.destination() + " - " + t.stage(), 186), x, rowY,
                    PanelText.TEXT, false);
            g.drawString(font, "Day " + t.day() + " of " + t.totalDays() + ", " + t.villagers() + " villagers, "
                    + t.animals() + " animals", x, rowY + ROW - 1, PanelText.MUTED, false);
            if (!t.where().isEmpty() && over(x, rowY, 240, 2 * ROW)) {
                tooltip = List.of(Component.literal("Currently around " + t.where()));
            }
            if (t.cancellable()) {
                button(g, x + 190, rowY + 3, 50, "Call off", true, () -> PacketDistributor.sendToServer(
                        new DiplomacyActionPayload(DiplomacyActionPayload.Action.CANCEL, t.id())));
            }
            rowY += 2 * ROW + 2;
        }

        rowY += 4;
        int bottom = topPos + 228;
        if (!data.reports().isEmpty() && rowY + 2 * ROW < bottom) {
            g.drawString(font, "Recent", x, rowY, PanelText.ACCENT, false);
            rowY += ROW;
            for (String report : data.reports()) {
                for (FormattedCharSequence line : font.split(Component.literal(report), 240)) {
                    if (rowY + 9 > bottom) return;
                    g.drawString(font, line, x, rowY, PanelText.MUTED, false);
                    rowY += 10;
                }
            }
        }
    }

    private void drawDestinations(GuiGraphics g, DiplomacySyncPayload data, int x, int y) {
        int visible = 7;
        List<Destination> list = data.destinations();
        scroll = Mth.clamp(scroll, 0, Math.max(0, list.size() - visible));
        int rowY = y;
        for (Destination d : list.subList(scroll, Math.min(list.size(), scroll + visible))) {
            row(g, x, rowY, 240, 22, d.villageId().equals(destination));
            g.drawString(font, d.name() + "  " + biomeName(d), x + 4, rowY + 3, PanelText.TEXT, false);
            g.drawString(font, d.distance() + " blocks, " + days(d.travelDays()) + " each way", x + 4, rowY + 13,
                    PanelText.MUTED, false);
            if (over(x, rowY, 240, 22)) {
                tooltip = List.of(
                        Component.literal(d.name()).withStyle(ChatFormatting.GREEN),
                        Component.literal("Biome: " + biomeName(d)),
                        Component.literal(String.format(Locale.ROOT, "Comfort: %.2fx (%s)", d.comfort(),
                                d.mood().toLowerCase(Locale.ROOT).replace('_', ' '))),
                        Component.literal("Villagers: " + d.villagers() + ", beds: " + d.beds()),
                        Component.literal("Pack animals: " + d.animals()),
                        Component.literal("As of its last visit").withStyle(ChatFormatting.DARK_GRAY));
            }
            spots.add(new Spot(x, rowY, 240, 22, button -> {
                if (!destination.equals(d.villageId())) {
                    destination = d.villageId();
                    wants.clear();
                    refresh();
                }
            }));
            rowY += 23;
        }
    }

    private void drawParty(GuiGraphics g, DiplomacySyncPayload data, int x, int y) {
        int visible = 14;
        g.drawString(font, "Villagers: " + villagers.size(), x, y, PanelText.ACCENT, false);
        List<Candidate> people = data.villagers();
        scroll = Mth.clamp(scroll, 0, Math.max(0, people.size() - visible));
        int rowY = y + ROW;
        for (Candidate v : people.subList(scroll, Math.min(people.size(), scroll + visible))) {
            boolean picked = villagers.contains(v.id());
            row(g, x, rowY, 118, ROW, picked);
            g.drawString(font, PanelText.fit(font, (picked ? "[x] " : "[ ] ") + v.name(), 114), x + 2, rowY + 2,
                    PanelText.TEXT, false);
            if (over(x, rowY, 118, ROW)) {
                tooltip = List.of(Component.literal(v.name()),
                        Component.literal("Level " + v.level() + " " + PanelText.professionLabel(v.profession()))
                                .withStyle(ChatFormatting.GRAY));
            }
            spots.add(new Spot(x, rowY, 118, ROW, button -> toggle(villagers, v.id(), DiplomacySendPayload.MAX_VILLAGERS)));
            rowY += ROW;
        }

        int ax = x + 122;
        g.drawString(font, "Pack animals: " + animals.size(), ax, y, PanelText.ACCENT, false);
        List<Animal> beasts = data.animals();
        sideScroll = Mth.clamp(sideScroll, 0, Math.max(0, beasts.size() - visible));
        rowY = y + ROW;
        for (Animal a : beasts.subList(sideScroll, Math.min(beasts.size(), sideScroll + visible))) {
            boolean picked = animals.contains(a.id());
            boolean usable = a.problem().isEmpty();
            row(g, ax, rowY, 118, ROW, picked);
            String label = (picked ? "[x] " : usable ? "[ ] " : "  -  ") + a.name() + (a.chest() ? " (chest)" : "");
            g.drawString(font, PanelText.fit(font, label, 114), ax + 2, rowY + 2,
                    usable ? PanelText.TEXT : PanelText.MUTED, false);
            if (over(ax, rowY, 118, ROW)) {
                tooltip = List.of(Component.literal(a.name()),
                        Component.literal(a.distance() + " blocks from the market").withStyle(ChatFormatting.GRAY),
                        Component.literal(usable ? "Ready" : "Unavailable: " + a.problem())
                                .withStyle(usable ? ChatFormatting.GREEN : ChatFormatting.RED));
            }
            if (usable) {
                spots.add(new Spot(ax, rowY, 118, ROW, button -> toggle(animals, a.id(), DiplomacySendPayload.MAX_ANIMALS)));
            }
            rowY += ROW;
        }
    }

    private void drawCargo(GuiGraphics g, DiplomacySyncPayload data, int x, int y) {
        int max = (int) Math.min(Integer.MAX_VALUE, data.bank() / 9L);
        g.drawString(font, "Emeralds: " + emeralds + " of " + max, x, y + 2, PanelText.TEXT, false);
        int[] changes = {-64, -8, -1, 1, 8, 64};
        for (int i = 0; i < changes.length; i++) {
            int change = changes[i];
            button(g, x + i * 29, y + 13, 27, (change > 0 ? "+" : "") + change, true,
                    () -> emeralds = Mth.clamp(emeralds + change, 0, max));
        }
        button(g, x + changes.length * 29, y + 13, 27, "All", true, () -> emeralds = max);

        g.drawString(font, "Village stock (click to add, right-click to remove)", x, y + 32, PanelText.MUTED, false);
        drawGrid(g, data.stock(), x, y + 43, 6, false, (line, button) -> {
            ItemKey key = ItemKey.of(line.stack());
            int amount = Screen.hasShiftDown() ? 64 : 1;
            int now = cargo.getOrDefault(key, 0);
            if (now == 0 && button == 0 && cargo.size() >= DiplomacySendPayload.MAX_CARGO_LINES) return;
            set(cargo, key, Mth.clamp(now + (button == 1 ? -amount : amount), 0, line.count()));
        }, (line, lines) -> {
            lines.add(Component.literal("Sending " + cargo.getOrDefault(ItemKey.of(line.stack()), 0)
                    + " of " + line.count()).withStyle(ChatFormatting.GREEN));
            lines.add(Component.literal("Shift-click for 64").withStyle(ChatFormatting.DARK_GRAY));
        }, cargo);
    }

    private void drawShopping(GuiGraphics g, DiplomacySyncPayload data, int x, int y) {
        g.drawString(font, "For sale there", x, y, PanelText.MUTED, false);
        List<StockLine> shop = data.shopVillage().equals(destination) ? data.shopStock() : List.of();
        drawGrid(g, shop, x, y + 10, 3, false, (line, button) -> want(line.stack()),
                (line, lines) -> lines.add(Component.literal("In stock: " + line.count())
                        .withStyle(ChatFormatting.GREEN)), null);

        g.drawString(font, "Or click something you carry", x, y + 68, PanelText.MUTED, false);
        List<StockLine> carried = new ArrayList<>();
        for (int i = 0; i < 36 && i < playerInventory.getContainerSize(); i++) {
            ItemStack stack = ItemData.filterGhost(playerInventory.getItem(i));
            if (!stack.isEmpty() && carried.stream()
                    .noneMatch(l -> ItemStack.isSameItemSameComponents(l.stack(), stack))) {
                carried.add(new StockLine(stack, 0));
            }
        }
        drawGrid(g, carried, x, y + 78, 3, true, (line, button) -> want(line.stack()), (line, lines) -> { }, null);

        g.drawString(font, "Shopping list (right-click lowers)", x, y + 136, PanelText.ACCENT, false);
        int sx = x;
        for (Map.Entry<ItemKey, Integer> entry : new ArrayList<>(wants.entrySet())) {
            ItemStack stack = entry.getKey().toStack(1);
            slot(g, sx, y + 146, stack, compact(entry.getValue()), true);
            if (over(sx, y + 146, SLOT, SLOT)) {
                List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(minecraft, stack));
                lines.add(Component.literal("Buy up to " + entry.getValue()).withStyle(ChatFormatting.GREEN));
                lines.add(Component.literal("Shift-click for 16").withStyle(ChatFormatting.DARK_GRAY));
                tooltip = lines;
            }
            spots.add(new Spot(sx, y + 146, SLOT, SLOT, button -> {
                int amount = Screen.hasShiftDown() ? 16 : 1;
                set(wants, entry.getKey(), Mth.clamp(entry.getValue() + (button == 1 ? -amount : amount), 0, 4096));
            }));
            sx += SLOT + 2;
        }
    }

    private void want(ItemStack stack) {
        ItemStack filter = ItemData.filterGhost(stack);
        if (filter.isEmpty()) return;
        ItemKey key = ItemKey.of(filter);
        int amount = Screen.hasShiftDown() ? 16 : 1;
        if (!wants.containsKey(key) && wants.size() >= DiplomacySendPayload.MAX_WANT_LINES) return;
        wants.merge(key, amount, (a, b) -> Math.min(4096, a + b));
    }

    private void drawReview(GuiGraphics g, DiplomacySyncPayload data, int x, int y) {
        Destination d = chosenDestination(data);
        if (d == null) {
            g.drawString(font, "That village is no longer listed.", x, y, PanelText.WARN, false);
            return;
        }
        boolean caravan = tab == Tab.CARAVAN;
        int travel = d.travelDays();
        int total = caravan ? 2 * travel + 2 : travel + 1;
        List<String> lines = new ArrayList<>();
        lines.add("To " + d.name() + " (" + biomeName(d) + ", " + d.distance() + " blocks)");
        lines.add(villagers.size() + " villagers, " + animals.size() + " pack animals");
        if (caravan) {
            int items = cargo.values().stream().mapToInt(Integer::intValue).sum();
            lines.add("Taking " + items + " items and " + emeralds + " emeralds");
            lines.add("Shopping for " + wants.values().stream().mapToInt(Integer::intValue).sum() + " items");
        } else {
            lines.add("They will not come back.");
        }
        lines.add("");
        lines.add("Estimated time");
        lines.add("  Preparing here: 1 day");
        lines.add("  Travel there: " + days(travel));
        if (caravan) {
            lines.add("  Arrival and trading: 1 day");
            lines.add("  Travel home: " + days(travel));
        }
        lines.add("  Total: about " + days(total) + (caravan ? " round trip" : ""));
        lines.add("  (" + total * 20 + " minutes of play without sleeping)");
        for (String line : lines) {
            g.drawString(font, PanelText.fit(font, line, 240), x, y, PanelText.TEXT, false);
            y += ROW;
        }
    }

    private void send(DiplomacySyncPayload data) {
        if (chosenDestination(data) == null) return;
        boolean caravan = tab == Tab.CARAVAN;
        PacketDistributor.sendToServer(new DiplomacySendPayload(
                caravan, destination, List.copyOf(villagers), List.copyOf(animals),
                caravan ? lines(cargo) : List.of(), caravan ? emeralds : 0, caravan ? lines(wants) : List.of()));
    }

    // ------------------------------------------------------------------ widgets

    /** A scrolling grid of items. {@code picked} shows the chosen amount over the ones already selected. */
    private void drawGrid(GuiGraphics g, List<StockLine> list, int x, int y, int rows, boolean secondary,
                          java.util.function.ObjIntConsumer<StockLine> onClick,
                          java.util.function.BiConsumer<StockLine, List<Component>> extraTooltip,
                          @Nullable Map<ItemKey, Integer> picked) {
        g.fill(x, y, x + GRID_COLS * SLOT + 2, y + rows * SLOT + 2, PanelText.BG);
        if (list.isEmpty()) {
            g.drawString(font, "Nothing", x + 4, y + 4, PanelText.MUTED, false);
            return;
        }
        int hiddenRows = Math.max(0, (list.size() + GRID_COLS - 1) / GRID_COLS - rows);
        int offset = Mth.clamp(secondary ? sideScroll : scroll, 0, hiddenRows);
        if (secondary) sideScroll = offset;
        else scroll = offset;

        for (int i = offset * GRID_COLS; i < list.size() && i < (offset + rows) * GRID_COLS; i++) {
            StockLine line = list.get(i);
            int sx = x + 1 + (i % GRID_COLS) * SLOT;
            int sy = y + 1 + (i / GRID_COLS - offset) * SLOT;
            int chosen = picked != null ? picked.getOrDefault(ItemKey.of(line.stack()), 0) : 0;
            slot(g, sx, sy, line.stack(), chosen > 0 ? compact(chosen) : line.count() > 0 ? compact(line.count()) : "",
                    chosen > 0);
            if (over(sx, sy, SLOT, SLOT)) {
                List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(minecraft, line.stack()));
                extraTooltip.accept(line, lines);
                tooltip = lines;
            }
            spots.add(new Spot(sx, sy, SLOT, SLOT, button -> onClick.accept(line, button)));
        }
    }

    private void slot(GuiGraphics g, int x, int y, ItemStack stack, String count, boolean selected) {
        if (selected) g.fill(x, y, x + SLOT, y + SLOT, SELECTED);
        else if (over(x, y, SLOT, SLOT)) g.fill(x, y, x + SLOT, y + SLOT, HOVER);
        g.renderItem(stack, x + 1, y + 1);
        g.renderItemDecorations(font, stack, x + 1, y + 1, count);
    }

    private void row(GuiGraphics g, int x, int y, int w, int h, boolean selected) {
        g.fill(x, y, x + w, y + h, PanelText.BG);
        if (selected) g.fill(x, y, x + w, y + h, SELECTED);
        else if (over(x, y, w, h)) g.fill(x, y, x + w, y + h, HOVER);
    }

    private void button(GuiGraphics g, int x, int y, int w, String label, boolean enabled, Runnable action) {
        g.fill(x, y, x + w, y + 14, PanelText.BG);
        if (enabled && over(x, y, w, 14)) g.fill(x, y, x + w, y + 14, SELECTED);
        g.renderOutline(x, y, w, 14, enabled ? PANEL_BORDER : PanelText.BORDER);
        g.drawString(font, label, x + (w - font.width(label)) / 2, y + 3,
                enabled ? PanelText.TEXT : PanelText.MUTED, false);
        if (enabled) {
            spots.add(new Spot(x, y, w, 14, mouseButton -> action.run()));
        }
    }

    // ------------------------------------------------------------------ helpers

    private boolean over(int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
    }

    private static void toggle(Set<UUID> set, UUID id, int max) {
        if (!set.remove(id) && set.size() < max) set.add(id);
    }

    private static void set(Map<ItemKey, Integer> map, ItemKey key, int count) {
        if (count <= 0) map.remove(key);
        else map.put(key, count);
    }

    private static List<StockLine> lines(Map<ItemKey, Integer> map) {
        List<StockLine> out = new ArrayList<>();
        map.forEach((key, count) -> out.add(new StockLine(key.toStack(1), count)));
        return out;
    }

    private static String compact(int count) {
        return count >= 1000 ? (count / 1000) + "k" : Integer.toString(count);
    }

    private static String days(int count) {
        return count + (count == 1 ? " day" : " days");
    }

    private static String biomeName(Destination d) {
        String key = "biome." + d.biome().getNamespace() + "." + d.biome().getPath();
        return I18n.exists(key) ? I18n.get(key) : d.biome().getPath().replace('_', ' ');
    }

    // ------------------------------------------------------------------ input

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, 8, 6, PanelText.TEXT, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        if (tooltip != null) {
            g.renderComponentTooltip(font, tooltip, mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        for (Spot spot : List.copyOf(spots)) {
            if (mouseX >= spot.x() && mouseX < spot.x() + spot.w()
                    && mouseY >= spot.y() && mouseY < spot.y() + spot.h()) {
                spot.onClick().accept(button);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int change = scrollY > 0 ? -1 : 1;
        // The right-hand animal list and the inventory grid scroll on their own
        boolean side = step == Step.PARTY && mouseX >= leftPos + 130
                || step == Step.SHOPPING && mouseY >= topPos + 116;
        if (side) sideScroll = Math.max(0, sideScroll + change);
        else scroll = Math.max(0, scroll + change);
        return true;
    }
}
