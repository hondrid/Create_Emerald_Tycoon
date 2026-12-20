package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.VillagerRoster.VillagerInfo;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** The scrolling villager list on the left of the Chronicle and Jobs panels. */
final class RosterList {
    static final int WIDTH = 72;
    private static final int ROW_H = 11;

    private final Font font;
    private final ManagementMenu menu;
    private final Predicate<VillagerInfo> filter;

    @Nullable
    private UUID selected;
    private double scroll = 0.0;
    private int x, y, h;

    RosterList(Font font, ManagementMenu menu, Predicate<VillagerInfo> filter) {
        this.font = font;
        this.menu = menu;
        this.filter = filter;
    }

    private List<VillagerInfo> visible() {
        List<VillagerInfo> out = new ArrayList<>();
        for (VillagerInfo v : menu.getRoster()) {
            if (filter.test(v)) {
                out.add(v);
            }
        }
        return out;
    }

    /** The selected villager; falls back to the first one so there is always a selection. */
    @Nullable
    VillagerInfo selectedInfo() {
        List<VillagerInfo> list = visible();
        for (VillagerInfo v : list) {
            if (v.id().equals(selected)) {
                return v;
            }
        }
        if (!list.isEmpty()) {
            selected = list.get(0).id();
            return list.get(0);
        }
        selected = null;
        return null;
    }

    void render(GuiGraphics g, int x, int y, int h, int mouseX, int mouseY) {
        this.x = x;
        this.y = y;
        this.h = h;
        List<VillagerInfo> list = visible();
        selectedInfo();

        g.fill(x, y, x + WIDTH, y + h, PanelText.BG);
        g.renderOutline(x, y, WIDTH, h, PanelText.BORDER);
        if (list.isEmpty()) {
            g.drawString(font, "No villagers", x + 4, y + 4, PanelText.MUTED, false);
            return;
        }

        scroll = Mth.clamp(scroll, 0.0, Math.max(0, list.size() * ROW_H + 4 - h));
        g.enableScissor(x + 1, y + 1, x + WIDTH - 1, y + h - 1);
        int rowY = y + 2 - (int) scroll;
        for (VillagerInfo v : list) {
            boolean isSel = v.id().equals(selected);
            boolean hover = mouseX >= x && mouseX < x + WIDTH && mouseY >= y && mouseY < y + h
                    && mouseY >= rowY && mouseY < rowY + ROW_H;
            if (isSel) {
                g.fill(x + 1, rowY, x + WIDTH - 1, rowY + ROW_H, 0x663CCB7F);
            } else if (hover) {
                g.fill(x + 1, rowY, x + WIDTH - 1, rowY + ROW_H, 0x223CCB7F);
            }
            String level = "L" + v.level();
            int nameMax = WIDTH - 8 - font.width(level);
            g.drawString(font, PanelText.fit(font, v.name(), nameMax), x + 3, rowY + 2,
                    isSel ? PanelText.ACCENT : PanelText.TEXT, false);
            g.drawString(font, level, x + WIDTH - 3 - font.width(level), rowY + 2, PanelText.MUTED, false);
            rowY += ROW_H;
        }
        g.disableScissor();
    }

    /** Returns true when the click landed on the list (and selects the row under it). */
    boolean mouseClicked(double mouseX, double mouseY) {
        if (mouseX < x || mouseX >= x + WIDTH || mouseY < y || mouseY >= y + h) {
            return false;
        }
        List<VillagerInfo> list = visible();
        int idx = (int) ((mouseY - y - 2 + scroll) / ROW_H);
        if (idx >= 0 && idx < list.size()) {
            selected = list.get(idx).id();
        }
        return true;
    }

    boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (mouseX < x || mouseX >= x + WIDTH || mouseY < y || mouseY >= y + h) {
            return false;
        }
        double max = Math.max(0, visible().size() * ROW_H + 4 - h);
        scroll = Mth.clamp(scroll - scrollY * ROW_H, 0.0, max);
        return true;
    }
}
