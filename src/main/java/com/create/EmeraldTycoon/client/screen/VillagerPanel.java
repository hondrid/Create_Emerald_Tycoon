package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.VillagerRoster.OfferInfo;
import com.create.EmeraldTycoon.economy.VillagerRoster.VillagerInfo;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.network.FulfillTradePayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * People tab: villager list on the left, selected villager's XP and trades on the right.
 * Click a trade to run it once; Shift-click runs it up to 8 times. The server does the real work.
 */
final class VillagerPanel {
    private static final int BG = 0xFF1B1F24;
    private static final int BORDER = 0xFF3A424D;
    private static final int TEXT = 0xF0F4F8;
    private static final int ACCENT = 0x5CE69A;
    private static final int MUTED = 0x9AA5B1;

    private static final int LIST_W = 72;
    private static final int ROW_H = 11;
    private static final int OFFER_H = 20;
    private static final int HEADER_H = 40;

    private final Font font;
    private final GeneralMarketMenu menu;
    private final Inventory inventory;

    @Nullable
    private UUID selected;
    private double listScroll = 0.0;
    private double offerScroll = 0.0;

    // layout from the last render, reused by click/scroll handling
    private int px, py, pw, ph;

    // hover results from the last render, used by renderTooltip
    private ItemStack hoverStack = ItemStack.EMPTY;
    @Nullable
    private OfferInfo hoverOffer;

    VillagerPanel(Font font, GeneralMarketMenu menu, Inventory inventory) {
        this.font = font;
        this.menu = menu;
        this.inventory = inventory;
    }

    // ------------------------------------------------------------------ rendering

    void render(GuiGraphics g, int x, int y, int w, int h, int mouseX, int mouseY) {
        px = x;
        py = y;
        pw = w;
        ph = h;
        hoverStack = ItemStack.EMPTY;
        hoverOffer = null;

        List<VillagerInfo> roster = menu.getRoster();
        VillagerInfo sel = selectedInfo();

        // ---- list
        g.fill(px, py, px + LIST_W, py + ph, BG);
        g.renderOutline(px, py, LIST_W, ph, BORDER);
        if (roster.isEmpty()) {
            g.drawString(font, "No villagers", px + 4, py + 4, MUTED, false);
        }
        g.enableScissor(px + 1, py + 1, px + LIST_W - 1, py + ph - 1);
        int rowY = py + 2 - (int) listScroll;
        for (VillagerInfo v : roster) {
            boolean isSel = v.id().equals(selected);
            boolean hover = mouseX >= px && mouseX < px + LIST_W && mouseY >= py && mouseY < py + ph
                    && mouseY >= rowY && mouseY < rowY + ROW_H;
            if (isSel) {
                g.fill(px + 1, rowY, px + LIST_W - 1, rowY + ROW_H, 0x663CCB7F);
            } else if (hover) {
                g.fill(px + 1, rowY, px + LIST_W - 1, rowY + ROW_H, 0x223CCB7F);
            }
            String level = "L" + v.level();
            int nameMax = LIST_W - 8 - font.width(level);
            g.drawString(font, fit(v.name(), nameMax), px + 3, rowY + 2, isSel ? ACCENT : TEXT, false);
            g.drawString(font, level, px + LIST_W - 3 - font.width(level), rowY + 2, MUTED, false);
            rowY += ROW_H;
        }
        g.disableScissor();

        // ---- detail
        int dx = px + LIST_W + 4;
        int dw = pw - LIST_W - 4;
        g.fill(dx, py, dx + dw, py + ph, BG);
        g.renderOutline(dx, py, dw, ph, BORDER);
        if (sel == null) {
            return;
        }

        g.drawString(font, fit(sel.name(), dw - 8), dx + 4, py + 3, ACCENT, false);
        String sub = professionLabel(sel.professionId()) + "  Lv " + sel.level();
        g.drawString(font, fit(sub, dw - 8), dx + 4, py + 13, TEXT, false);
        drawXpBar(g, sel, dx + 4, py + 24, dw - 8);

        int top = py + HEADER_H;
        int bottom = py + ph - 1;
        if (sel.offers().isEmpty()) {
            g.drawString(font, "No trades", dx + 4, top + 4, MUTED, false);
            return;
        }

        g.enableScissor(dx + 1, top, dx + dw - 1, bottom);
        int oy = top + 1 - (int) offerScroll;
        for (OfferInfo o : sel.offers()) {
            boolean affordable = canAfford(o);
            boolean rowHover = mouseX >= dx + 1 && mouseX < dx + dw - 1
                    && mouseY >= Math.max(oy, top) && mouseY < Math.min(oy + OFFER_H - 2, bottom);

            int bg = o.outOfStock() ? 0x44B33A3A
                    : affordable ? (rowHover ? 0x553CCB7F : 0x333CCB7F)
                    : 0x22FFFFFF;
            g.fill(dx + 2, oy, dx + dw - 2, oy + OFFER_H - 2, bg);

            int ix = dx + 4;
            drawStack(g, o.costA(), ix, oy + 1, mouseX, mouseY, top, bottom);
            if (!o.costB().isEmpty()) {
                drawStack(g, o.costB(), ix + 18, oy + 1, mouseX, mouseY, top, bottom);
            }
            g.drawString(font, ">", ix + 38, oy + 6, MUTED, false);
            drawStack(g, o.result(), ix + 48, oy + 1, mouseX, mouseY, top, bottom);

            String xp = "+" + o.xp();
            g.drawString(font, xp, dx + dw - 5 - font.width(xp), oy + 6, ACCENT, false);

            if (rowHover) {
                hoverOffer = o;
            }
            oy += OFFER_H;
        }
        g.disableScissor();
    }

    void renderTooltip(GuiGraphics g, int mouseX, int mouseY) {
        if (!hoverStack.isEmpty()) {
            g.renderTooltip(font, hoverStack, mouseX, mouseY);
            return;
        }
        if (hoverOffer != null) {
            List<Component> tip = new ArrayList<>();
            if (hoverOffer.outOfStock()) {
                tip.add(Component.literal("Out of stock").withStyle(ChatFormatting.RED));
                tip.add(Component.literal("Villagers restock at their workstation.").withStyle(ChatFormatting.GRAY));
            } else if (!canAfford(hoverOffer)) {
                tip.add(Component.literal("You're missing items").withStyle(ChatFormatting.YELLOW));
            } else {
                tip.add(Component.literal("Click to trade").withStyle(ChatFormatting.GREEN));
                tip.add(Component.literal("Shift-click: up to x8").withStyle(ChatFormatting.GRAY));
            }
            tip.add(Component.literal("Uses " + hoverOffer.uses() + "/" + hoverOffer.maxUses()
                    + "   Villager XP +" + hoverOffer.xp()).withStyle(ChatFormatting.GRAY));
            g.renderComponentTooltip(font, tip, mouseX, mouseY);
        }
    }

    private void drawStack(GuiGraphics g, ItemStack stack, int x, int y, int mouseX, int mouseY, int clipTop, int clipBottom) {
        if (stack.isEmpty()) {
            return;
        }
        g.renderItem(stack, x, y);
        g.renderItemDecorations(font, stack, x, y);
        if (mouseX >= x && mouseX < x + 16
                && mouseY >= Math.max(y, clipTop) && mouseY < Math.min(y + 16, clipBottom)) {
            hoverStack = stack;
        }
    }

    private void drawXpBar(GuiGraphics g, VillagerInfo v, int x, int y, int w) {
        int next = v.nextLevelXp();
        float fraction = 1.0f;
        String label = "MAX LEVEL";
        if (next >= 0) {
            int floor = v.levelFloorXp();
            int span = Math.max(1, next - floor);
            fraction = Mth.clamp((v.xp() - floor) / (float) span, 0.0f, 1.0f);
            label = v.xp() + " / " + next + " XP";
        }
        g.fill(x, y, x + w, y + 5, 0xFF14181D);
        g.fill(x, y, x + Math.round(w * fraction), y + 5, 0xFF3CCB7F);
        g.drawString(font, label, x, y + 7, MUTED, false);
    }

    // ------------------------------------------------------------------ input

    boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        List<VillagerInfo> roster = menu.getRoster();

        if (mouseX >= px && mouseX < px + LIST_W && mouseY >= py && mouseY < py + ph) {
            int idx = (int) ((mouseY - py - 2 + listScroll) / ROW_H);
            if (idx >= 0 && idx < roster.size()) {
                selected = roster.get(idx).id();
                offerScroll = 0.0;
            }
            return true;
        }

        VillagerInfo sel = selectedInfo();
        int dx = px + LIST_W + 4;
        int dw = pw - LIST_W - 4;
        int top = py + HEADER_H;
        if (sel != null && mouseX >= dx && mouseX < dx + dw && mouseY >= top && mouseY < py + ph) {
            int idx = (int) ((mouseY - top - 1 + offerScroll) / OFFER_H);
            if (idx >= 0 && idx < sel.offers().size()) {
                OfferInfo offer = sel.offers().get(idx);
                if (!offer.outOfStock() && canAfford(offer)) {
                    PacketDistributor.sendToServer(new FulfillTradePayload(
                            menu.getMarketPos(), sel.id(), offer.index(), Screen.hasShiftDown() ? 8 : 1));
                }
            }
            return true;
        }
        return false;
    }

    boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (mouseX >= px && mouseX < px + LIST_W && mouseY >= py && mouseY < py + ph) {
            double max = Math.max(0, menu.getRoster().size() * ROW_H + 4 - ph);
            listScroll = Mth.clamp(listScroll - scrollY * ROW_H, 0.0, max);
            return true;
        }
        VillagerInfo sel = selectedInfo();
        int dx = px + LIST_W + 4;
        int dw = pw - LIST_W - 4;
        if (sel != null && mouseX >= dx && mouseX < dx + dw && mouseY >= py + HEADER_H && mouseY < py + ph) {
            double max = Math.max(0, sel.offers().size() * OFFER_H + 2 - (ph - HEADER_H));
            offerScroll = Mth.clamp(offerScroll - scrollY * OFFER_H, 0.0, max);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ helpers

    @Nullable
    private VillagerInfo selectedInfo() {
        List<VillagerInfo> roster = menu.getRoster();
        for (VillagerInfo v : roster) {
            if (v.id().equals(selected)) {
                return v;
            }
        }
        if (!roster.isEmpty()) {
            selected = roster.get(0).id();
            return roster.get(0);
        }
        selected = null;
        return null;
    }

    /** Client-side affordability, for colouring only. The server re-checks everything. */
    private boolean canAfford(OfferInfo o) {
        ItemStack a = o.costA();
        ItemStack b = o.costB();
        if (a.isEmpty()) {
            return false;
        }
        if (!b.isEmpty() && ItemStack.isSameItemSameComponents(a, b)) {
            return count(a) >= a.getCount() + b.getCount();
        }
        return count(a) >= a.getCount() && (b.isEmpty() || count(b) >= b.getCount());
    }

    private int count(ItemStack match) {
        int total = 0;
        for (ItemStack stack : inventory.items) {
            if (!stack.isEmpty() && ItemStack.isSameItemSameComponents(stack, match)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private String fit(String raw, int maxWidth) {
        if (font.width(raw) <= maxWidth) {
            return raw;
        }
        int avail = Math.max(0, maxWidth - font.width("..."));
        return font.plainSubstrByWidth(raw, avail) + "...";
    }

    private static String professionLabel(ResourceLocation id) {
        if (id.getPath().equals("none")) {
            return "Unemployed";
        }
        String key = id.getNamespace().equals("minecraft")
                ? "entity.minecraft.villager." + id.getPath()
                : "entity.minecraft.villager." + id.getNamespace() + "." + id.getPath();
        if (I18n.exists(key)) {
            return I18n.get(key);
        }
        String path = id.getPath().replace('_', ' ');
        return path.isEmpty() ? "Villager" : path.substring(0, 1).toUpperCase(Locale.ROOT) + path.substring(1);
    }
}
