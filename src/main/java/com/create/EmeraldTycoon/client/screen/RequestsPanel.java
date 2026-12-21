package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.CraftingCatalog;
import com.create.EmeraldTycoon.economy.RequestFilter;
import com.create.EmeraldTycoon.economy.VillagerRoster.VillagerInfo;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import com.create.EmeraldTycoon.network.RequestActionPayload;
import com.create.EmeraldTycoon.network.RequestQuotePayload;
import com.create.EmeraldTycoon.network.RequestsPayload;
import com.create.EmeraldTycoon.network.RequestsPayload.RequestInfo;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Requests tab: ask a villager to craft something. Pick a villager on the left, then browse or search every
 * crafting-grid item the server allows. The villager crafts it over the next days using the VILLAGE STOCK as
 * ingredients and the result goes back into the stock; the player pays an emerald fee up front.
 *
 * "New order" places an order; "Queue" lists every open order in the village (so orders for a villager who has
 * died can still be seen and cancelled).
 */
final class RequestsPanel {
    private static final int COLS = 8;
    private static final int SLOT = 18;
    private static final int ROWS = 3;
    private static final int QUEUE_H = 20;
    private static final int MAX_TILES = 6;

    private static final int MODE_Y = 24;
    private static final int SEARCH_Y = 37;
    private static final int GRID_Y = 51;
    private static final int PREVIEW_Y = 108;
    private static final int TILE_Y = 126;
    private static final int TILE_W = 26;
    private static final int CTRL_Y = 153;
    private static final int QUEUE_Y = 38;

    private enum Mode { NEW, QUEUE }

    private record Entry(ResourceLocation id, ItemStack stack, String name, String key,
                         List<CraftingCatalog.Recipe> recipes) {}

    private final Font font;
    private final ManagementMenu menu;
    private final Inventory inventory;
    private final RosterList list;
    private final EditBox search;

    private Mode mode = Mode.NEW;
    @Nullable
    private RequestFilter.Rules builtRules;
    private List<Entry> all = List.of();
    private List<Entry> filtered = List.of();
    @Nullable
    private String lastQuery;
    @Nullable
    private RequestsPayload stockFor;
    private Map<ResourceLocation, Integer> stock = Map.of();

    private double gridScroll = 0.0;
    private double queueScroll = 0.0;
    @Nullable
    private ResourceLocation selected;
    private int crafts = 1;
    @Nullable
    private String quoteKey;

    private int px, py, pw, ph;
    private ItemStack hoverStack = ItemStack.EMPTY;
    @Nullable
    private List<Component> hoverTip;

    RequestsPanel(Font font, ManagementMenu menu, Inventory inventory) {
        this.font = font;
        this.menu = menu;
        this.inventory = inventory;
        this.list = new RosterList(font, menu, v -> {
            String path = v.professionId().getPath();
            return !path.equals("none") && !path.equals("nitwit");
        });
        this.search = new EditBox(font, 0, 0, 100, 12, Component.literal("Search"));
        this.search.setMaxLength(40);
        this.search.setHint(Component.literal("Search craftable items"));
    }

    /** Asks the server to price the current selection whenever the item or quantity changes. */
    void tick() {
        if (menu.getRequests() == null || selected == null) {
            return;
        }
        String key = selected + "x" + crafts;
        if (!key.equals(quoteKey)) {
            quoteKey = key;
            PacketDistributor.sendToServer(RequestActionPayload.quote(selected, crafts));
        }
    }

    // ------------------------------------------------------------------ data

    private void ensureData() {
        RequestsPayload info = menu.getRequests();
        if (info == null) {
            return;
        }
        if (info != stockFor) {
            Map<ResourceLocation, Integer> map = new HashMap<>();
            for (RequestsPayload.StockEntry s : info.stock()) {
                map.put(s.item(), s.count());
            }
            stock = map;
            stockFor = info;
        }
        if (builtRules == null || !builtRules.equals(info.rules())) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) {
                return;
            }
            List<Entry> entries = new ArrayList<>();
            for (Map.Entry<ResourceLocation, List<CraftingCatalog.Recipe>> e
                    : CraftingCatalog.index(mc.level.getRecipeManager(), mc.level.registryAccess()).entrySet()) {
                Item item = BuiltInRegistries.ITEM.get(e.getKey());
                if (item == Items.AIR || !RequestFilter.allowed(info.rules(), item)) {
                    continue;
                }
                ItemStack stack = new ItemStack(item);
                String name = stack.getHoverName().getString();
                entries.add(new Entry(e.getKey(), stack, name,
                        (name + " " + e.getKey()).toLowerCase(Locale.ROOT), e.getValue()));
            }
            entries.sort(Comparator.comparing(Entry::name, String.CASE_INSENSITIVE_ORDER));
            all = entries;
            builtRules = info.rules();
            lastQuery = null;
        }
        String query = search.getValue().trim().toLowerCase(Locale.ROOT);
        if (!query.equals(lastQuery)) {
            List<Entry> result = new ArrayList<>();
            for (Entry entry : all) {
                if (query.isEmpty() || entry.key().contains(query)) {
                    result.add(entry);
                }
            }
            filtered = result;
            lastQuery = query;
            gridScroll = 0.0;
        }
    }

    @Nullable
    private Entry selectedEntry() {
        if (selected == null) {
            return null;
        }
        for (Entry entry : all) {
            if (entry.id().equals(selected)) {
                return entry;
            }
        }
        return null;
    }

    @Nullable
    private RequestQuotePayload currentQuote() {
        RequestQuotePayload quote = menu.getQuote();
        return quote != null && quote.item().equals(selected) && quote.crafts() == crafts ? quote : null;
    }

    /** Total village stock across the items this ingredient accepts, like the server counts it. */
    private int stockOf(CraftingCatalog.Req req) {
        long total = 0L;
        for (ResourceLocation option : req.options()) {
            total += stock.getOrDefault(option, 0);
        }
        return (int) Math.min(total, Integer.MAX_VALUE);
    }

    private static String nameOf(ResourceLocation id) {
        return new ItemStack(BuiltInRegistries.ITEM.get(id)).getHoverName().getString();
    }

    private static int openFor(RequestsPayload info, UUID villagerId) {
        int count = 0;
        for (RequestInfo r : info.requests()) {
            if (r.villagerId().equals(villagerId)) {
                count++;
            }
        }
        return count;
    }

    // ------------------------------------------------------------------ rendering

    void render(GuiGraphics g, int x, int y, int w, int h, int mouseX, int mouseY) {
        px = x;
        py = y;
        pw = w;
        ph = h;
        hoverStack = ItemStack.EMPTY;
        hoverTip = null;
        list.render(g, x, y, h, mouseX, mouseY);

        int dx = x + RosterList.WIDTH + 4;
        int dw = w - RosterList.WIDTH - 4;
        g.fill(dx, y, dx + dw, y + h, PanelText.BG);
        g.renderOutline(dx, y, dw, h, PanelText.BORDER);

        VillagerInfo sel = list.selectedInfo();
        RequestsPayload info = menu.getRequests();
        if (sel == null) {
            g.drawString(font, "No villager with a profession", dx + 4, y + 4, PanelText.MUTED, false);
            return;
        }
        g.drawString(font, PanelText.fit(font, sel.name(), dw - 8), dx + 4, y + 3, PanelText.ACCENT, false);
        if (info == null) {
            g.drawString(font, "Loading...", dx + 4, y + 13, PanelText.MUTED, false);
            return;
        }
        if (!info.enabled()) {
            g.drawString(font, PanelText.fit(font, "Requests are turned off on this server.", dw - 8),
                    dx + 4, y + 13, PanelText.WARN, false);
            return;
        }
        ensureData();

        int queued = openFor(info, sel.id());
        String sub = PanelText.professionLabel(sel.professionId()) + "  Lv " + sel.level()
                + "  Orders " + queued + "/" + info.maxQueue();
        g.drawString(font, PanelText.fit(font, sub, dw - 8), dx + 4, y + 13, PanelText.TEXT, false);

        button(g, dx + 4, y + MODE_Y, 56, 11, "New order", mode == Mode.NEW, true, mouseX, mouseY);
        button(g, dx + 64, y + MODE_Y, 76, 11, "Queue (" + info.requests().size() + ")", mode == Mode.QUEUE, true, mouseX, mouseY);

        if (mode == Mode.NEW) {
            renderNew(g, dx, dw, y, sel, info, queued, mouseX, mouseY);
        } else {
            renderQueue(g, dx, dw, y, h, info, mouseX, mouseY);
        }
    }

    private void renderNew(GuiGraphics g, int dx, int dw, int y, VillagerInfo sel, RequestsPayload info,
                           int queued, int mouseX, int mouseY) {
        search.setX(dx + 4);
        search.setY(y + SEARCH_Y);
        search.setWidth(dw - 8);
        search.render(g, mouseX, mouseY, 0.0f);

        // Item grid
        int gx = dx + 4;
        int gy = y + GRID_Y;
        int totalRows = (filtered.size() + COLS - 1) / COLS;
        gridScroll = Mth.clamp(gridScroll, 0.0, Math.max(0, totalRows - ROWS));
        int firstRow = (int) Math.round(gridScroll);
        for (int row = 0; row < ROWS; row++) {
            for (int col = 0; col < COLS; col++) {
                int idx = (firstRow + row) * COLS + col;
                int sx = gx + col * SLOT;
                int sy = gy + row * SLOT;
                boolean hover = mouseX >= sx && mouseX < sx + SLOT && mouseY >= sy && mouseY < sy + SLOT;
                Entry entry = idx < filtered.size() ? filtered.get(idx) : null;
                boolean chosen = entry != null && entry.id().equals(selected);
                g.fill(sx, sy, sx + SLOT - 1, sy + SLOT - 1,
                        chosen ? 0x663CCB7F : hover && entry != null ? 0x443CCB7F : 0xFF14181D);
                g.renderOutline(sx, sy, SLOT - 1, SLOT - 1, PanelText.BORDER);
                if (entry != null) {
                    g.renderItem(entry.stack(), sx + 1, sy + 1);
                    if (hover) {
                        hoverStack = entry.stack();
                    }
                }
            }
        }
        if (totalRows > ROWS) {
            int trackX = gx + COLS * SLOT + 2;
            int trackH = ROWS * SLOT - 1;
            g.fill(trackX, gy, trackX + 4, gy + trackH, 0xFF14181D);
            int thumbH = Math.max(8, Math.round(trackH * (ROWS / (float) totalRows)));
            int thumbY = gy + Math.round((float) (gridScroll / (totalRows - ROWS)) * (trackH - thumbH));
            g.fill(trackX, thumbY, trackX + 4, thumbY + thumbH, 0xFF3CCB7F);
        }
        if (filtered.isEmpty() && builtRules != null) {
            g.drawString(font, PanelText.fit(font, all.isEmpty() ? "No items are enabled on this server" : "Nothing matches",
                    COLS * SLOT - 8), gx + 4, gy + 4, PanelText.MUTED, false);
        }

        Entry entry = selectedEntry();
        if (entry == null) {
            g.drawString(font, PanelText.fit(font, "Pick an item to order. Ingredients come from", dw - 8),
                    dx + 4, y + PREVIEW_Y + 2, PanelText.MUTED, false);
            g.drawString(font, PanelText.fit(font, "the village stock; you pay a fee in emeralds.", dw - 8),
                    dx + 4, y + PREVIEW_Y + 12, PanelText.MUTED, false);
            return;
        }

        // Preview: item, units per craft and the fee
        RequestQuotePayload quote = currentQuote();
        int perCraft = entry.recipes().get(0).resultCount();
        g.renderItem(entry.stack(), dx + 4, y + PREVIEW_Y);
        String fee;
        int feeColor = PanelText.MUTED;
        boolean affordable = false;
        if (quote == null) {
            fee = "Fee ...";
        } else if (!quote.problem().isEmpty()) {
            fee = "";
        } else {
            long balance = GeneralMarketMenu.countPlayerEmeraldFragments(inventory.player);
            affordable = balance >= quote.fee();
            fee = quote.fee() == 0L ? "Free" : "Fee " + GeneralMarketMenu.formatFragments(quote.fee());
            feeColor = affordable ? PanelText.ACCENT : PanelText.BAD;
        }
        int feeW = font.width(fee);
        g.drawString(font, PanelText.fit(font, entry.name(), dw - 32 - feeW), dx + 24, y + PREVIEW_Y, PanelText.TEXT, false);
        g.drawString(font, "Makes " + (perCraft * crafts) + " (" + perCraft + " per craft)", dx + 24, y + PREVIEW_Y + 9, PanelText.MUTED, false);
        if (!fee.isEmpty()) {
            g.drawString(font, fee, dx + dw - 4 - feeW, y + PREVIEW_Y, feeColor, false);
        }

        // Ingredients, taken from the village stock
        if (quote != null && !quote.problem().isEmpty()) {
            g.drawString(font, PanelText.fit(font, quote.problem(), dw - 8), dx + 4, y + TILE_Y + 8, PanelText.WARN, false);
        } else {
            List<CraftingCatalog.Req> reqs = entry.recipes().get(0).reqs();
            for (int i = 0; i < reqs.size() && i < MAX_TILES; i++) {
                CraftingCatalog.Req req = reqs.get(i);
                int tx = dx + 4 + i * TILE_W;
                int ty = y + TILE_Y;
                long need = (long) req.count() * crafts;
                int have = stockOf(req);
                ResourceLocation shown = req.options().get((int) ((Util.getMillis() / 1000L) % req.options().size()));
                g.renderItem(new ItemStack(BuiltInRegistries.ITEM.get(shown)), tx + 5, ty);
                String text = have + "/" + need;
                float scale = 0.75f;
                int textW = Math.round(font.width(text) * scale);
                g.pose().pushPose();
                g.pose().translate(tx + (TILE_W - textW) / 2.0f, ty + 17, 0);
                g.pose().scale(scale, scale, 1.0f);
                g.drawString(font, text, 0, 0, have >= need ? PanelText.ACCENT : PanelText.BAD, false);
                g.pose().popPose();
                if (mouseX >= tx && mouseX < tx + TILE_W && mouseY >= ty && mouseY < ty + 26) {
                    hoverTip = tileTooltip(req, need, have, entry.recipes().size());
                }
            }
            if (reqs.size() > MAX_TILES) {
                g.drawString(font, "+" + (reqs.size() - MAX_TILES), dx + dw - 4 - font.width("+" + (reqs.size() - MAX_TILES)),
                        y + TILE_Y + 8, PanelText.MUTED, false);
            }
        }

        // Quantity and order button
        int cy = y + CTRL_Y;
        button(g, dx + 4, cy, 12, 12, "-", false, crafts > 1, mouseX, mouseY);
        String amount = crafts + " craft" + (crafts == 1 ? "" : "s");
        g.drawString(font, amount, dx + 18 + (34 - font.width(amount)) / 2, cy + 2, PanelText.TEXT, false);
        button(g, dx + 54, cy, 12, 12, "+", false, crafts < info.maxCrafts(), mouseX, mouseY);
        boolean canOrder = quote != null && quote.problem().isEmpty() && affordable && queued < info.maxQueue();
        button(g, dx + dw - 4 - 62, cy, 62, 12, "Order", false, canOrder, mouseX, mouseY);
        if (mouseX >= dx + dw - 66 && mouseX < dx + dw - 4 && mouseY >= cy && mouseY < cy + 12) {
            hoverTip = orderTooltip(quote, affordable, queued, info, sel);
        }
    }

    private void renderQueue(GuiGraphics g, int dx, int dw, int y, int h, RequestsPayload info, int mouseX, int mouseY) {
        search.setFocused(false);
        int top = y + QUEUE_Y;
        int bottom = y + h - 1;
        List<RequestInfo> orders = info.requests();
        if (orders.isEmpty()) {
            g.drawString(font, "No open orders in this village.", dx + 6, top + 4, PanelText.MUTED, false);
            return;
        }
        queueScroll = Mth.clamp(queueScroll, 0.0, Math.max(0, orders.size() * QUEUE_H + 2 - (h - QUEUE_Y)));
        g.enableScissor(dx + 1, top, dx + dw - 1, bottom);
        int oy = top + 1 - (int) queueScroll;
        for (RequestInfo r : orders) {
            boolean rowHover = mouseX >= dx + 1 && mouseX < dx + dw - 1
                    && mouseY >= Math.max(oy, top) && mouseY < Math.min(oy + QUEUE_H - 2, bottom);
            g.fill(dx + 2, oy, dx + dw - 2, oy + QUEUE_H - 2,
                    r.waiting() ? 0x33F59E0B : rowHover ? 0x553CCB7F : 0x333CCB7F);
            ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(r.item()));
            g.renderItem(stack, dx + 4, oy + 1);
            if (mouseX >= dx + 4 && mouseX < dx + 20 && mouseY >= Math.max(oy + 1, top) && mouseY < Math.min(oy + 17, bottom)) {
                hoverStack = stack;
            }
            String title = stack.getHoverName().getString() + "  " + r.done() + "/" + r.total();
            g.drawString(font, PanelText.fit(font, title, dw - 54), dx + 24, oy + 2, PanelText.TEXT, false);
            String line = (r.waiting() ? "Waiting: " : "") + r.villagerName() + " for " + r.owner();
            g.drawString(font, PanelText.fit(font, line, dw - 54), dx + 24, oy + 10,
                    r.waiting() ? PanelText.WARN : PanelText.MUTED, false);
            button(g, dx + dw - 18, oy + 3, 12, 12, "x", false, r.canCancel(), mouseX, mouseY);
            if (rowHover && hoverStack.isEmpty()) {
                hoverTip = queueTooltip(r);
            }
            oy += QUEUE_H;
        }
        g.disableScissor();
    }

    private void button(GuiGraphics g, int x, int y, int w, int h, String text, boolean selectedStyle,
                        boolean enabled, int mouseX, int mouseY) {
        boolean hover = enabled && mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
        int bg = selectedStyle ? 0xFF2E8B57 : hover ? 0xFF2E8B57 : enabled ? 0xFF24523A : 0xFF2A2F36;
        g.fill(x, y, x + w, y + h, bg);
        g.renderOutline(x, y, w, h, PanelText.BORDER);
        g.drawString(font, text, x + (w - font.width(text)) / 2, y + (h - 8) / 2 + 1,
                enabled || selectedStyle ? PanelText.TEXT : PanelText.MUTED, false);
    }

    private List<Component> tileTooltip(CraftingCatalog.Req req, long need, int have, int recipeCount) {
        List<Component> tip = new ArrayList<>();
        tip.add(Component.literal("Needs " + need + " from the village stock").withStyle(ChatFormatting.YELLOW));
        tip.add(Component.literal("In stock: " + have).withStyle(have >= need ? ChatFormatting.GREEN : ChatFormatting.RED));
        if (req.options().size() > 1) {
            tip.add(Component.literal("Any of:").withStyle(ChatFormatting.GRAY));
            for (int i = 0; i < req.options().size() && i < 8; i++) {
                ResourceLocation option = req.options().get(i);
                tip.add(Component.literal("  " + nameOf(option) + " (" + stock.getOrDefault(option, 0) + ")")
                        .withStyle(ChatFormatting.GRAY));
            }
        }
        if (recipeCount > 1) {
            tip.add(Component.literal("Other recipes are used when this one can't be covered.").withStyle(ChatFormatting.DARK_GRAY));
        }
        return tip;
    }

    private List<Component> orderTooltip(@Nullable RequestQuotePayload quote, boolean affordable, int queued,
                                         RequestsPayload info, VillagerInfo sel) {
        List<Component> tip = new ArrayList<>();
        if (quote == null) {
            tip.add(Component.literal("Checking the price...").withStyle(ChatFormatting.GRAY));
        } else if (!quote.problem().isEmpty()) {
            tip.add(Component.literal(quote.problem()).withStyle(ChatFormatting.RED));
        } else if (queued >= info.maxQueue()) {
            tip.add(Component.literal(sel.name() + "'s queue is full.").withStyle(ChatFormatting.RED));
        } else if (!affordable) {
            tip.add(Component.literal("You can't afford the fee.").withStyle(ChatFormatting.RED));
        } else {
            tip.add(Component.literal("Pay the fee and place the order").withStyle(ChatFormatting.GREEN));
            tip.add(Component.literal(sel.name() + " crafts up to " + info.craftsPerDay() + " a day,")
                    .withStyle(ChatFormatting.GRAY));
            tip.add(Component.literal("as long as the village stock has the ingredients.").withStyle(ChatFormatting.GRAY));
        }
        return tip;
    }

    private List<Component> queueTooltip(RequestInfo r) {
        List<Component> tip = new ArrayList<>();
        tip.add(Component.literal("Ordered by " + r.owner() + " from " + r.villagerName()).withStyle(ChatFormatting.YELLOW));
        tip.add(Component.literal("Fee paid: " + GeneralMarketMenu.formatFragments(r.feePaid())).withStyle(ChatFormatting.GRAY));
        if (r.waiting()) {
            tip.add(Component.literal("The village stock is missing ingredients.").withStyle(ChatFormatting.GOLD));
        }
        tip.add(Component.literal(r.canCancel() ? "Click x to cancel (unfinished crafts are refunded)"
                : "Only the owner can cancel this").withStyle(ChatFormatting.GRAY));
        return tip;
    }

    void renderTooltip(GuiGraphics g, int mouseX, int mouseY) {
        if (!hoverStack.isEmpty()) {
            g.renderTooltip(font, hoverStack, mouseX, mouseY);
        } else if (hoverTip != null) {
            g.renderComponentTooltip(font, hoverTip, mouseX, mouseY);
        }
    }

    // ------------------------------------------------------------------ input

    boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (mode == Mode.NEW && search.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) {
            return false;
        }
        if (list.mouseClicked(mouseX, mouseY)) {
            return true;
        }
        VillagerInfo sel = list.selectedInfo();
        RequestsPayload info = menu.getRequests();
        int dx = px + RosterList.WIDTH + 4;
        int dw = pw - RosterList.WIDTH - 4;
        if (sel == null || info == null || !info.enabled()
                || mouseX < dx || mouseX >= dx + dw || mouseY < py || mouseY >= py + ph) {
            return false;
        }

        if (inside(mouseX, mouseY, dx + 4, py + MODE_Y, 56, 11)) {
            mode = Mode.NEW;
            return true;
        }
        if (inside(mouseX, mouseY, dx + 64, py + MODE_Y, 76, 11)) {
            mode = Mode.QUEUE;
            search.setFocused(false);
            return true;
        }

        if (mode == Mode.QUEUE) {
            List<RequestInfo> orders = info.requests();
            int top = py + QUEUE_Y;
            if (mouseY >= top) {
                int idx = (int) ((mouseY - top - 1 + queueScroll) / QUEUE_H);
                if (idx >= 0 && idx < orders.size() && mouseX >= dx + dw - 18 && mouseX < dx + dw - 6) {
                    RequestInfo r = orders.get(idx);
                    if (r.canCancel()) {
                        PacketDistributor.sendToServer(RequestActionPayload.cancel(r.id()));
                    }
                }
            }
            return true;
        }

        // New order: item grid
        int gx = dx + 4;
        int gy = py + GRID_Y;
        if (mouseX >= gx && mouseX < gx + COLS * SLOT && mouseY >= gy && mouseY < gy + ROWS * SLOT) {
            int idx = ((int) Math.round(gridScroll) + (int) ((mouseY - gy) / SLOT)) * COLS + (int) ((mouseX - gx) / SLOT);
            if (idx >= 0 && idx < filtered.size()) {
                selected = filtered.get(idx).id();
                crafts = 1;
                quoteKey = null;
                menu.setQuote(null);
            }
            return true;
        }

        int cy = py + CTRL_Y;
        int step = Screen.hasShiftDown() ? 8 : 1;
        if (inside(mouseX, mouseY, dx + 4, cy, 12, 12)) {
            crafts = Math.max(1, crafts - step);
            return true;
        }
        if (inside(mouseX, mouseY, dx + 54, cy, 12, 12)) {
            crafts = Math.min(info.maxCrafts(), crafts + step);
            return true;
        }
        if (inside(mouseX, mouseY, dx + dw - 66, cy, 62, 12) && selected != null) {
            RequestQuotePayload quote = currentQuote();
            long balance = GeneralMarketMenu.countPlayerEmeraldFragments(inventory.player);
            if (quote != null && quote.problem().isEmpty() && balance >= quote.fee()
                    && openFor(info, sel.id()) < info.maxQueue()) {
                PacketDistributor.sendToServer(RequestActionPayload.submit(sel.id(), selected, crafts));
            }
            return true;
        }
        return true;
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (list.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        int dx = px + RosterList.WIDTH + 4;
        if (mode == Mode.NEW && mouseX >= dx && mouseX < px + pw && mouseY >= py + GRID_Y && mouseY < py + PREVIEW_Y) {
            int totalRows = (filtered.size() + COLS - 1) / COLS;
            gridScroll = Mth.clamp(gridScroll - scrollY, 0.0, Math.max(0, totalRows - ROWS));
            return true;
        }
        if (mode == Mode.QUEUE && mouseX >= dx && mouseX < px + pw && mouseY >= py + QUEUE_Y && mouseY < py + ph) {
            RequestsPayload info = menu.getRequests();
            int rows = info != null ? info.requests().size() : 0;
            queueScroll = Mth.clamp(queueScroll - scrollY * QUEUE_H, 0.0, Math.max(0, rows * QUEUE_H + 2 - (ph - QUEUE_Y)));
            return true;
        }
        return false;
    }

    /** While the search box has focus it gets the keys, so typing "e" doesn't close the screen. */
    boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (mode == Mode.NEW && search.isFocused() && keyCode != 256) {
            search.keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        return false;
    }

    boolean charTyped(char codePoint, int modifiers) {
        return mode == Mode.NEW && search.isFocused() && search.charTyped(codePoint, modifiers);
    }
}
