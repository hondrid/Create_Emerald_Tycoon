package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.VillagerProfiler;
import com.create.EmeraldTycoon.economy.VillagerRoster.VillagerInfo;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import com.create.EmeraldTycoon.network.ManagementActionPayload;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Chronicle tab: villager list on the left; on the right the selected villager's comfort, their current
 * thoughts and a scrolling diary, a bit like a Dwarf Fortress thoughts-and-log screen.
 */
final class VillagerLogPanel {
    private static final int HEADER_H = 44;
    private static final int LINE_H = 10;
    private static final int SCROLL_W = 4;

    private record Line(FormattedCharSequence text, int color) {}

    private final Font font;
    private final ManagementMenu menu;
    private final RosterList list;

    private double bodyScroll = 0.0;
    private int maxScroll = 0;
    private int bx, by, bw, bh;     // body rectangle from the last render

    @Nullable
    private UUID shownFor;
    @Nullable
    private UUID requestedFor;
    private int sinceRequest = 0;

    @Nullable
    private VillagerProfiler.Profile builtFrom;
    private int builtWidth = -1;
    private List<Line> lines = List.of();

    VillagerLogPanel(Font font, ManagementMenu menu) {
        this.font = font;
        this.menu = menu;
        this.list = new RosterList(font, menu, v -> true);
    }

    /** Called every client tick: asks the server for the selected villager's chronicle, then refreshes it. */
    void tick() {
        VillagerInfo sel = list.selectedInfo();
        if (sel == null) {
            return;
        }
        if (!sel.id().equals(requestedFor) || ++sinceRequest >= 40) {
            requestedFor = sel.id();
            sinceRequest = 0;
            PacketDistributor.sendToServer(new ManagementActionPayload(
                    ManagementActionPayload.ActionType.REQUEST_PROFILE, ManagementMenu.TAB_LOG, sel.id()));
        }
    }

    void render(GuiGraphics g, int x, int y, int w, int h, int mouseX, int mouseY) {
        list.render(g, x, y, h, mouseX, mouseY);

        int dx = x + RosterList.WIDTH + 4;
        int dw = w - RosterList.WIDTH - 4;
        g.fill(dx, y, dx + dw, y + h, PanelText.BG);
        g.renderOutline(dx, y, dw, h, PanelText.BORDER);

        VillagerInfo sel = list.selectedInfo();
        if (sel == null) {
            return;
        }
        if (!sel.id().equals(shownFor)) {
            shownFor = sel.id();
            bodyScroll = 0.0;
        }

        VillagerProfiler.Profile p = menu.getProfile();
        if (p == null || !p.id().equals(sel.id())) {
            g.drawString(font, "Reading the chronicle...", dx + 4, y + 4, PanelText.MUTED, false);
            return;
        }

        g.drawString(font, PanelText.fit(font, p.name(), dw - 8), dx + 4, y + 3, PanelText.ACCENT, false);
        String sub = PanelText.professionLabel(p.professionId()) + "  Lv " + p.level() + "  " + p.xp() + " XP";
        g.drawString(font, PanelText.fit(font, sub, dw - 8), dx + 4, y + 13, PanelText.TEXT, false);

        int moodColor = moodColor(p.comfort());
        String mood = String.format(Locale.ROOT, "Comfort %.2fx  %s", p.comfort(), p.moodLabel());
        g.drawString(font, PanelText.fit(font, mood, dw - 8), dx + 4, y + 24, moodColor, false);

        // Comfort bar: the centre mark is 1.00x, the full bar is 2.00x
        int barX = dx + 4;
        int barW = dw - 8;
        int barY = y + 35;
        g.fill(barX, barY, barX + barW, barY + 4, 0xFF14181D);
        int filled = Math.round(barW * Mth.clamp(p.comfort() / 2.0f, 0.0f, 1.0f));
        g.fill(barX, barY, barX + filled, barY + 4, PanelText.opaque(moodColor));
        g.fill(barX + barW / 2, barY - 1, barX + barW / 2 + 1, barY + 5, 0xFFF0F4F8);

        // Body: thoughts, then the diary
        bx = dx + 1;
        by = y + HEADER_H;
        bw = dw - 2;
        bh = h - HEADER_H - 1;
        int wrapW = dw - 8 - SCROLL_W - 3;
        if (builtFrom != p || builtWidth != wrapW) {
            lines = buildLines(p, wrapW);
            builtFrom = p;
            builtWidth = wrapW;
        }
        int total = lines.size() * LINE_H + 4;
        maxScroll = Math.max(0, total - bh);
        bodyScroll = Mth.clamp(bodyScroll, 0.0, maxScroll);

        g.enableScissor(bx, by, bx + bw, by + bh);
        int ly = by + 2 - (int) bodyScroll;
        for (Line line : lines) {
            if (ly + LINE_H >= by && ly <= by + bh) {
                g.drawString(font, line.text(), dx + 4, ly, line.color(), false);
            }
            ly += LINE_H;
        }
        g.disableScissor();

        if (maxScroll > 0) {
            int trackX = dx + dw - SCROLL_W - 2;
            g.fill(trackX, by, trackX + SCROLL_W, by + bh, 0xFF14181D);
            int thumbH = Math.max(8, Math.round(bh * (bh / (float) total)));
            int thumbY = by + Math.round((float) (bodyScroll / maxScroll) * (bh - thumbH));
            g.fill(trackX, thumbY, trackX + SCROLL_W, thumbY + thumbH, 0xFF3CCB7F);
        }
    }

    private List<Line> buildLines(VillagerProfiler.Profile p, int wrapW) {
        List<Line> out = new ArrayList<>();
        out.add(new Line(Component.literal("Thoughts").getVisualOrderText(), PanelText.ACCENT));
        for (VillagerProfiler.Thought t : p.thoughts()) {
            int color = t.delta() > 0.001f ? PanelText.ACCENT : t.delta() < -0.001f ? PanelText.BAD : PanelText.MUTED;
            String text = String.format(Locale.ROOT, "%+.2f ", t.delta()) + t.text();
            for (FormattedCharSequence seq : font.split(Component.literal(text), wrapW)) {
                out.add(new Line(seq, color));
            }
        }
        out.add(new Line(FormattedCharSequence.EMPTY, PanelText.MUTED));
        out.add(new Line(Component.literal("Diary").getVisualOrderText(), PanelText.ACCENT));
        if (p.log().isEmpty()) {
            for (FormattedCharSequence seq : font.split(
                    Component.literal("Nothing written yet. Entries appear as days pass."), wrapW)) {
                out.add(new Line(seq, PanelText.MUTED));
            }
        }
        for (VillagerProfiler.LogLine entry : p.log()) {
            for (FormattedCharSequence seq : font.split(
                    Component.literal("Day " + entry.day() + ": " + entry.text()), wrapW)) {
                out.add(new Line(seq, PanelText.TEXT));
            }
        }
        return out;
    }

    private static int moodColor(float comfort) {
        if (comfort < 0.90f) return PanelText.BAD;
        if (comfort < 1.10f) return PanelText.WARN;
        return PanelText.ACCENT;
    }

    boolean mouseClicked(double mouseX, double mouseY, int button) {
        return button == 0 && list.mouseClicked(mouseX, mouseY);
    }

    boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (list.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        if (maxScroll > 0 && mouseX >= bx && mouseX < bx + bw && mouseY >= by && mouseY < by + bh) {
            bodyScroll = Mth.clamp(bodyScroll - scrollY * LINE_H * 2, 0.0, maxScroll);
            return true;
        }
        return false;
    }
}
