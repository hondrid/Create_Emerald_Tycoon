package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.VillagerProfiler;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.menu.VillagerMenu;
import com.create.EmeraldTycoon.network.RequestActionPayload;
import com.create.EmeraldTycoon.network.RequestsPayload;
import com.create.EmeraldTycoon.network.RequestsPayload.InputInfo;
import com.create.EmeraldTycoon.network.RequestsPayload.OfferInfo;
import com.create.EmeraldTycoon.network.RequestsPayload.OrderInfo;
import com.create.EmeraldTycoon.network.RequestsPayload.VillagerRequests;
import com.create.EmeraldTycoon.network.RequestsPayload.WishInfo;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Requests tab of the villager menu. For the villager you are talking to:
 *  - their wish, if they have one: click to hand over the item from your inventory. The villager is delighted
 *    for a week, which lifts their comfort;
 *  - the special items their profession can make (enchanted gear from smiths and so on): click to order one.
 *    The fee is paid up front; the ingredients come out of the village stock and the finished item joins it;
 *  - open orders: click one that has not started to cancel it for a refund. This includes orders of villagers
 *    who are no longer around, so they can still be cancelled.
 */
final class RequestsPanel {
    private static final int WISH_H = 28;
    private static final int OFFER_H = 28;
    private static final int ORDER_H = 22;
    private static final int HEAD_H = 12;
    private static final int NOTE_H = 12;

    private enum Kind { HEADING, NOTE, WISH, OFFER, ORDER }

    /** One line of the scrolling list. */
    private record Row(Kind kind, int height, String text, @Nullable WishInfo wish, @Nullable OfferInfo offer,
                       @Nullable OrderInfo order, boolean locked) {
        static Row heading(String text) {
            return new Row(Kind.HEADING, HEAD_H, text, null, null, null, false);
        }

        static Row note(String text) {
            return new Row(Kind.NOTE, NOTE_H, text, null, null, null, false);
        }
    }

    private final Font font;
    private final VillagerMenu menu;
    private final Inventory playerInventory;
    private final Map<ResourceLocation, ItemStack> stacks = new HashMap<>();

    private double scroll = 0.0;
    private int px, py, pw, ph;

    private ItemStack hoverStack = ItemStack.EMPTY;
    @Nullable
    private List<Component> hoverTip;

    RequestsPanel(Font font, VillagerMenu menu, Inventory playerInventory) {
        this.font = font;
        this.menu = menu;
        this.playerInventory = playerInventory;
    }

    private ItemStack stackOf(ResourceLocation id) {
        return stacks.computeIfAbsent(id, key -> new ItemStack(BuiltInRegistries.ITEM.get(key)));
    }

    private String nameOf(ResourceLocation id) {
        return stackOf(id).getHoverName().getString();
    }

    /** How many of the item the player carries as plain stacks (the only kind a villager accepts). */
    private int carried(ResourceLocation id) {
        Item item = BuiltInRegistries.ITEM.get(id);
        int total = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = playerInventory.getItem(i);
            if (stack.is(item) && ItemData.isPlain(stack)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    // ------------------------------------------------------------------ rows

    private List<Row> rows(VillagerProfiler.Profile sel) {
        RequestsPayload data = menu.getRequests();
        List<Row> rows = new ArrayList<>();
        if (data == null) {
            return rows;
        }
        VillagerRequests req = menu.getVillagerRequests();

        rows.add(Row.heading("Wish"));
        if (req != null && req.wish() != null) {
            rows.add(new Row(Kind.WISH, WISH_H, "", req.wish(), null, null, false));
        } else {
            rows.add(Row.note("Nothing right now. They ask now and then."));
        }

        List<OfferInfo> offers = List.of();
        for (RequestsPayload.ProfessionOffers prof : data.professions()) {
            if (prof.profession().equals(sel.professionId())) {
                offers = prof.offers();
            }
        }
        rows.add(Row.heading("Special orders"));
        if (offers.isEmpty()) {
            rows.add(Row.note(PanelText.professionLabel(sel.professionId()) + " makes no special items."));
        }
        for (OfferInfo offer : offers) {
            rows.add(new Row(Kind.OFFER, OFFER_H, "", null, offer, null, offer.tier() > sel.level()));
        }

        // The server sends this villager's orders plus those of villagers who are no longer around
        if (!data.orders().isEmpty()) {
            rows.add(Row.heading("Orders"));
            for (OrderInfo order : data.orders()) {
                rows.add(new Row(Kind.ORDER, ORDER_H, "", null, null, order, false));
            }
        }
        return rows;
    }

    private static int contentHeight(List<Row> rows) {
        int height = 2;
        for (Row row : rows) {
            height += row.height();
        }
        return height;
    }

    // ------------------------------------------------------------------ drawing

    void render(GuiGraphics g, int x, int y, int w, int h, int mouseX, int mouseY) {
        px = x;
        py = y;
        pw = w;
        ph = h;
        hoverStack = ItemStack.EMPTY;
        hoverTip = null;

        g.fill(x, y, x + w, y + h, PanelText.BG);
        g.renderOutline(x, y, w, h, PanelText.BORDER);

        VillagerProfiler.Profile sel = menu.getProfile();
        if (sel == null || menu.getRequests() == null) {
            g.drawString(font, "Loading...", x + 4, y + 4, PanelText.MUTED, false);
            return;
        }

        List<Row> rows = rows(sel);
        int top = y + 1;
        int bottom = y + h - 1;
        int total = contentHeight(rows);
        scroll = Mth.clamp(scroll, 0.0, Math.max(0, total - (h - 2)));

        g.enableScissor(x + 1, top, x + w - 1, bottom);
        int oy = top + 1 - (int) scroll;
        for (Row row : rows) {
            boolean hover = mouseX >= x + 1 && mouseX < x + w - 1
                    && mouseY >= Math.max(oy, top) && mouseY < Math.min(oy + row.height() - 2, bottom);
            switch (row.kind()) {
                case HEADING -> g.drawString(font, row.text(), x + 6, oy + 2, PanelText.TEXT, false);
                case NOTE -> g.drawString(font, PanelText.fit(font, row.text(), w - 14), x + 6, oy + 1, PanelText.MUTED, false);
                case WISH -> drawWish(g, row.wish(), x, w, oy, top, bottom, mouseX, mouseY, hover, sel);
                case OFFER -> drawOffer(g, row.offer(), row.locked(), x, w, oy, top, bottom, mouseX, mouseY, hover, sel);
                case ORDER -> drawOrder(g, row.order(), x, w, oy, hover);
            }
            oy += row.height();
        }
        g.disableScissor();

        if (total > h - 2) {
            int viewH = h - 2;
            int trackX = x + w - 3;
            g.fill(trackX, top, trackX + 2, top + viewH, 0xFF14181D);
            int thumbH = Math.max(8, Math.round(viewH * (viewH / (float) total)));
            double max = total - (h - 2);
            int thumbY = top + Math.round((float) (scroll / max) * (viewH - thumbH));
            g.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, 0xFF3CCB7F);
        }
    }

    private void drawWish(GuiGraphics g, WishInfo wish, int dx, int dw, int oy, int top, int bottom,
                          int mouseX, int mouseY, boolean hover, VillagerProfiler.Profile sel) {
        int have = carried(wish.item());
        boolean enough = have >= wish.amount();
        g.fill(dx + 2, oy, dx + dw - 2, oy + WISH_H - 2, enough ? (hover ? 0x663CCB7F : 0x443CCB7F) : 0x22FFFFFF);

        ItemStack stack = stackOf(wish.item());
        g.renderItem(stack, dx + 4, oy + 5);
        int tx = dx + 24;
        int textW = dw - 30;
        g.drawString(font, PanelText.fit(font, "Wants " + wish.amount() + "x " + nameOf(wish.item()), textW),
                tx, oy + 2, PanelText.TEXT, false);
        String left = wish.daysLeft() + (wish.daysLeft() == 1 ? " day left" : " days left");
        g.drawString(font, PanelText.fit(font, "You have " + have + "  -  " + left, textW), tx, oy + 10,
                enough ? PanelText.MUTED : PanelText.WARN, false);
        g.drawString(font, PanelText.fit(font, enough ? "Click to give it" : "Not enough in your inventory", textW),
                tx, oy + 18, enough ? PanelText.ACCENT : PanelText.MUTED, false);

        if (mouseX >= dx + 4 && mouseX < dx + 20 && mouseY >= Math.max(oy + 5, top) && mouseY < Math.min(oy + 21, bottom)) {
            hoverStack = stack;
        } else if (hover) {
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal(enough ? "Click: give it to " + sel.name() : "Bring " + wish.amount() + "x "
                    + nameOf(wish.item()) + " to give")
                    .withStyle(enough ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
            tip.add(Component.literal("They will be delighted for a while, which").withStyle(ChatFormatting.GRAY));
            tip.add(Component.literal("raises their comfort and the village's.").withStyle(ChatFormatting.GRAY));
            tip.add(Component.literal("The item joins the village stock.").withStyle(ChatFormatting.GRAY));
            tip.add(Component.literal("Named or enchanted items are not taken.").withStyle(ChatFormatting.DARK_GRAY));
            hoverTip = tip;
        }
    }

    private void drawOffer(GuiGraphics g, OfferInfo offer, boolean locked, int dx, int dw, int oy, int top, int bottom,
                           int mouseX, int mouseY, boolean hover, VillagerProfiler.Profile sel) {
        g.fill(dx + 2, oy, dx + dw - 2, oy + OFFER_H - 2, locked ? 0x22FFFFFF : hover ? 0x553CCB7F : 0x333CCB7F);

        g.renderItem(offer.result(), dx + 4, oy + 5);
        int tx = dx + 24;
        int textW = dw - 30;
        g.drawString(font, PanelText.fit(font, offer.result().getHoverName().getString(), textW), tx, oy + 2,
                locked ? PanelText.MUTED : PanelText.TEXT, false);
        String detail = locked
                ? "Unlocks at level " + offer.tier()
                : String.format(Locale.ROOT, "Fee %s  %d %s", GeneralMarketMenu.formatFragments(offer.fee()),
                        offer.days(), offer.days() == 1 ? "day" : "days");
        g.drawString(font, PanelText.fit(font, detail, textW), tx, oy + 10, locked ? PanelText.WARN : PanelText.MUTED, false);
        boolean lacking = lacksStock(offer);
        g.drawString(font, PanelText.fit(font, inputsText(offer), textW), tx, oy + 18,
                locked ? PanelText.MUTED : lacking ? PanelText.WARN : PanelText.MUTED, false);

        if (mouseX >= dx + 4 && mouseX < dx + 20 && mouseY >= Math.max(oy + 5, top) && mouseY < Math.min(oy + 21, bottom)) {
            hoverStack = offer.result();
        } else if (hover) {
            List<Component> tip = new ArrayList<>();
            if (locked) {
                tip.add(Component.literal("Locked").withStyle(ChatFormatting.RED));
                tip.add(Component.literal("Unlocks when " + sel.name() + " reaches level " + offer.tier() + ".")
                        .withStyle(ChatFormatting.GRAY));
            } else {
                tip.add(Component.literal("Click: order this for " + GeneralMarketMenu.formatFragments(offer.fee()))
                        .withStyle(ChatFormatting.GREEN));
                tip.add(Component.literal("Paid now, into the village bank.").withStyle(ChatFormatting.GRAY));
            }
            tip.add(Component.literal("Taken from the village stock when work starts:").withStyle(ChatFormatting.YELLOW));
            for (InputInfo in : offer.inputs()) {
                boolean enough = in.stock() >= in.amount();
                tip.add(Component.literal("  " + in.amount() + " x " + nameOf(in.item()) + "  (stock " + in.stock() + ")")
                        .withStyle(enough ? ChatFormatting.GRAY : ChatFormatting.RED));
            }
            tip.add(Component.literal("Ready " + offer.days() + (offer.days() == 1 ? " day" : " days")
                    + " after the ingredients are in stock.").withStyle(ChatFormatting.GRAY));
            tip.add(Component.literal("The finished item joins the village stock.").withStyle(ChatFormatting.GRAY));
            hoverTip = tip;
        }
    }

    private void drawOrder(GuiGraphics g, OrderInfo order, int dx, int dw, int oy, boolean hover) {
        boolean waiting = order.daysLeft() < 0;
        g.fill(dx + 2, oy, dx + dw - 2, oy + ORDER_H - 2,
                waiting ? (hover ? 0x55F59E0B : 0x33F59E0B) : 0x333CCB7F);

        g.renderItem(order.result(), dx + 4, oy + 1);
        int tx = dx + 24;
        int textW = dw - 30;
        g.drawString(font, PanelText.fit(font, order.result().getHoverName().getString() + " for " + order.ownerName(), textW),
                tx, oy + 1, PanelText.TEXT, false);
        String status;
        if (!waiting) {
            status = "Being made: " + order.daysLeft() + (order.daysLeft() == 1 ? " day left" : " days left");
        } else if (!order.missing().isEmpty()) {
            status = "Needs " + order.missing().get(0).amount() + " " + nameOf(order.missing().get(0).item())
                    + (order.missing().size() > 1 ? " +" + (order.missing().size() - 1) : "");
        } else {
            status = "Waiting for " + order.villagerName();
        }
        g.drawString(font, PanelText.fit(font, status, textW), tx, oy + 10, waiting ? PanelText.WARN : PanelText.ACCENT, false);

        if (hover) {
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal(order.villagerName() + "'s order for " + order.ownerName()).withStyle(ChatFormatting.YELLOW));
            if (waiting) {
                tip.add(Component.literal("Click: cancel and get "
                        + GeneralMarketMenu.formatFragments(order.fee()) + " back").withStyle(ChatFormatting.GREEN));
                tip.add(Component.literal("Work starts once the village stock holds:").withStyle(ChatFormatting.GRAY));
                for (InputInfo in : order.missing()) {
                    tip.add(Component.literal("  still short: " + in.amount() + " x " + nameOf(in.item())
                            + "  (stock " + in.stock() + ")").withStyle(ChatFormatting.RED));
                }
            } else {
                tip.add(Component.literal("Already started, so it can't be cancelled.").withStyle(ChatFormatting.GRAY));
            }
            hoverTip = tip;
        }
    }

    private boolean lacksStock(OfferInfo offer) {
        for (InputInfo in : offer.inputs()) {
            if (in.stock() < in.amount()) {
                return true;
            }
        }
        return false;
    }

    private String inputsText(OfferInfo offer) {
        if (offer.inputs().isEmpty()) {
            return "Uses: nothing from stock";
        }
        List<String> parts = new ArrayList<>();
        for (InputInfo in : offer.inputs()) {
            parts.add(in.amount() + " " + nameOf(in.item()));
        }
        return "Uses: " + String.join(", ", parts);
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
        VillagerProfiler.Profile sel = menu.getProfile();
        if (button != 0 || sel == null || mouseX < px || mouseX >= px + pw || mouseY < py + 1 || mouseY >= py + ph) {
            return false;
        }
        int oy = py + 2 - (int) scroll;
        for (Row row : rows(sel)) {
            if (mouseY >= oy && mouseY < oy + row.height() - 2) {
                switch (row.kind()) {
                    case WISH -> PacketDistributor.sendToServer(RequestActionPayload.give(menu.getVillagerId()));
                    case OFFER -> {
                        if (!row.locked()) {
                            PacketDistributor.sendToServer(RequestActionPayload.order(menu.getVillagerId(), row.offer().key()));
                        }
                    }
                    case ORDER -> {
                        if (row.order().daysLeft() < 0) {
                            PacketDistributor.sendToServer(RequestActionPayload.cancel(row.order().id()));
                        }
                    }
                    default -> { }
                }
                return true;
            }
            oy += row.height();
        }
        return true;
    }

    boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        VillagerProfiler.Profile sel = menu.getProfile();
        if (sel != null && mouseX >= px && mouseX < px + pw && mouseY >= py && mouseY < py + ph) {
            double max = Math.max(0, contentHeight(rows(sel)) - (ph - 2));
            scroll = Mth.clamp(scroll - scrollY * OFFER_H, 0.0, max);
            return true;
        }
        return false;
    }
}
