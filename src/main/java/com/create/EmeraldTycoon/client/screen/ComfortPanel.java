package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.VillagerProfiler;
import com.create.EmeraldTycoon.economy.VillagerProfiler.Category;
import com.create.EmeraldTycoon.menu.VillagerMenu;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Comfort tab of the villager menu: the comfort score with its markers, what the villager does and how far they
 * are from the next level, every thought grouped by what it is about (with a subtotal for each group and the
 * sum that makes the score), the daily needs against the village stock, and the diary.
 */
final class ComfortPanel {
    private static final int HEADER_H = 26;
    private static final int LINE_H = 10;
    private static final int SCROLL_W = 4;
    private static final float MIN_COMFORT = 0.10f;
    private static final float MAX_COMFORT = 2.00f;

    private record Line(FormattedCharSequence text, int color) {}

    private final Font font;
    private final VillagerMenu menu;

    private double bodyScroll = 0.0;
    private int maxScroll = 0;
    private int bx, by, bw, bh;     // body rectangle from the last render

    @Nullable
    private VillagerProfiler.Profile builtFrom;
    private int builtWidth = -1;
    private List<Line> lines = List.of();

    ComfortPanel(Font font, VillagerMenu menu) {
        this.font = font;
        this.menu = menu;
    }

    void render(GuiGraphics g, int x, int y, int w, int h, int mouseX, int mouseY) {
        g.fill(x, y, x + w, y + h, PanelText.BG);
        g.renderOutline(x, y, w, h, PanelText.BORDER);

        VillagerProfiler.Profile p = menu.getProfile();
        if (p == null) {
            g.drawString(font, "Reading their mind...", x + 4, y + 4, PanelText.MUTED, false);
            return;
        }

        int moodColor = moodColor(p.comfort());
        String mood = String.format(Locale.ROOT, "Comfort %.2fx  %s", p.comfort(), p.moodLabel());
        g.drawString(font, PanelText.fit(font, mood, w - 8), x + 4, y + 3, moodColor, false);

        // Comfort bar: the full bar is 2.00x, the white mark is 1.00x and the red mark is where littering starts
        int barX = x + 4;
        int barW = w - 8;
        int barY = y + 15;
        g.fill(barX, barY, barX + barW, barY + 5, 0xFF14181D);
        int filled = Math.round(barW * Mth.clamp(p.comfort() / MAX_COMFORT, 0.0f, 1.0f));
        g.fill(barX, barY, barX + filled, barY + 5, PanelText.opaque(moodColor));
        g.fill(barX + barW / 2, barY - 1, barX + barW / 2 + 1, barY + 6, 0xFFF0F4F8);
        if (p.litterBelow() > 0.0f) {
            int markX = barX + Math.round(barW * Mth.clamp(p.litterBelow() / MAX_COMFORT, 0.0f, 1.0f));
            g.fill(markX, barY - 1, markX + 1, barY + 6, 0xFFE5584F);
        }

        bx = x + 1;
        by = y + HEADER_H;
        bw = w - 2;
        bh = h - HEADER_H - 1;
        int wrapW = w - 8 - SCROLL_W - 3;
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
                g.drawString(font, line.text(), x + 4, ly, line.color(), false);
            }
            ly += LINE_H;
        }
        g.disableScissor();

        if (maxScroll > 0) {
            int trackX = x + w - SCROLL_W - 2;
            g.fill(trackX, by, trackX + SCROLL_W, by + bh, 0xFF14181D);
            int thumbH = Math.max(8, Math.round(bh * (bh / (float) total)));
            int thumbY = by + Math.round((float) (bodyScroll / maxScroll) * (bh - thumbH));
            g.fill(trackX, thumbY, trackX + SCROLL_W, thumbY + thumbH, 0xFF3CCB7F);
        }
    }

    private void add(List<Line> out, String text, int color, int wrapW) {
        for (FormattedCharSequence seq : font.split(Component.literal(text), wrapW)) {
            out.add(new Line(seq, color));
        }
    }

    private void blank(List<Line> out) {
        out.add(new Line(FormattedCharSequence.EMPTY, PanelText.MUTED));
    }

    private List<Line> buildLines(VillagerProfiler.Profile p, int wrapW) {
        List<Line> out = new ArrayList<>();

        // ---- Overview
        add(out, "Overview", PanelText.ACCENT, wrapW);
        add(out, "Does: " + p.job(), PanelText.TEXT, wrapW);
        if (p.xpNext() < 0) {
            add(out, "Level " + p.level() + " (the highest)  " + p.xp() + " XP", PanelText.TEXT, wrapW);
        } else {
            add(out, "Level " + p.level() + "  " + p.xp() + " / " + p.xpNext() + " XP to level " + (p.level() + 1),
                    PanelText.TEXT, wrapW);
        }
        if (p.litterBelow() <= 0.0f) {
            add(out, "Littering is switched off.", PanelText.MUTED, wrapW);
        } else if (p.comfort() < p.litterBelow()) {
            add(out, String.format(Locale.ROOT, "Below %.2f, so they may drop litter (red mark).", p.litterBelow()),
                    PanelText.BAD, wrapW);
        } else {
            add(out, String.format(Locale.ROOT, "Above %.2f, so they keep the village tidy (red mark).", p.litterBelow()),
                    PanelText.MUTED, wrapW);
        }
        add(out, String.format(Locale.ROOT, "The village feels x%.2f; %d villagers, %d beds.",
                menu.getComfort(), menu.getVillagerCount(), menu.getBedCount()), PanelText.MUTED, wrapW);

        // ---- Thoughts by category, with a subtotal each
        blank(out);
        add(out, "What is on their mind", PanelText.ACCENT, wrapW);
        float sum = 0.0f;
        for (Category category : Category.values()) {
            float subtotal = 0.0f;
            List<VillagerProfiler.Thought> group = new ArrayList<>();
            for (VillagerProfiler.Thought t : p.thoughts()) {
                if (t.category() == category) {
                    group.add(t);
                    subtotal += t.delta();
                }
            }
            if (group.isEmpty()) {
                continue;
            }
            sum += subtotal;
            add(out, String.format(Locale.ROOT, "%s  %+.2f", category.label, subtotal), deltaColor(subtotal, PanelText.TEXT), wrapW);
            for (VillagerProfiler.Thought t : group) {
                add(out, String.format(Locale.ROOT, "  %+.2f ", t.delta()) + t.text(),
                        deltaColor(t.delta(), PanelText.MUTED), wrapW);
            }
        }
        float raw = 1.0f + sum;
        add(out, String.format(Locale.ROOT, "1.00 base %+.2f = %.2fx", sum, raw), PanelText.TEXT, wrapW);
        if (raw < MIN_COMFORT || raw > MAX_COMFORT) {
            add(out, String.format(Locale.ROOT, "Limited to between %.2f and %.2f.", MIN_COMFORT, MAX_COMFORT),
                    PanelText.MUTED, wrapW);
        }

        // ---- Needs against the village stock
        blank(out);
        add(out, "Needs each day (village stock)", PanelText.ACCENT, wrapW);
        if (p.needs().isEmpty()) {
            add(out, "Nothing from the village stock.", PanelText.MUTED, wrapW);
        }
        for (VillagerProfiler.Need need : p.needs()) {
            String name = new ItemStack(BuiltInRegistries.ITEM.get(need.item()))
                    .getHoverName().getString();
            boolean enough = need.stock() >= need.amount();
            add(out, need.amount() + "x " + name + (need.food() ? " (food)" : "") + "  -  stock " + need.stock(),
                    enough ? PanelText.MUTED : PanelText.WARN, wrapW);
        }

        // ---- Diary
        blank(out);
        add(out, "Diary", PanelText.ACCENT, wrapW);
        if (p.log().isEmpty()) {
            add(out, "Nothing written yet. Entries appear as days pass.", PanelText.MUTED, wrapW);
        }
        for (VillagerProfiler.LogLine entry : p.log()) {
            add(out, "Day " + entry.day() + ": " + entry.text(), PanelText.TEXT, wrapW);
        }
        return out;
    }

    private static int deltaColor(float delta, int neutral) {
        return delta > 0.001f ? PanelText.ACCENT : delta < -0.001f ? PanelText.BAD : neutral;
    }

    private static int moodColor(float comfort) {
        if (comfort < 0.90f) return PanelText.BAD;
        if (comfort < 1.10f) return PanelText.WARN;
        return PanelText.ACCENT;
    }

    boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (maxScroll > 0 && mouseX >= bx && mouseX < bx + bw && mouseY >= by && mouseY < by + bh) {
            bodyScroll = Mth.clamp(bodyScroll - scrollY * LINE_H * 2, 0.0, maxScroll);
            return true;
        }
        return false;
    }
}
