package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.project.BuilderJobs;
import com.create.EmeraldTycoon.economy.JobPlanner;
import com.create.EmeraldTycoon.economy.VillagerRoster.VillagerInfo;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import com.create.EmeraldTycoon.network.JobsPayload;
import com.create.EmeraldTycoon.network.JobsPayload.ItemAmount;
import com.create.EmeraldTycoon.network.JobsPayload.JobOption;
import com.create.EmeraldTycoon.network.JobsPayload.NeedInfo;
import com.create.EmeraldTycoon.network.SetJobPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Jobs tab: choose what each working villager does every day: make one of their profession's products,
 * pick at random, or rest. Tiers the villager has not reached are shown locked. Shift-click applies the
 * choice to every villager of the same profession in the village.
 *
 * Each product lists the items one day of making it uses up. Below the products the selected villager's
 * needs are split into what they use every day (food) and what the job adds on working days.
 */
final class JobsPanel {
    private static final int HEADER_H = 40;
    private static final int TOP_H = 28;        // random / idle / product rows
    private static final int NEED_H = 20;
    private static final int SUPPLY_HEAD_H = 12;
    private static final int SUB_HEAD_H = 11;

    private final Font font;
    private final ManagementMenu menu;
    private final RosterList list;
    private final Map<ResourceLocation, ItemStack> stacks = new HashMap<>();

    private double scroll = 0.0;
    private int px, py, pw, ph;

    @Nullable
    private UUID shownFor;
    private ItemStack hoverStack = ItemStack.EMPTY;
    @Nullable
    private List<Component> hoverTip;

    JobsPanel(Font font, ManagementMenu menu) {
        this.font = font;
        this.menu = menu;
        this.list = new RosterList(font, menu, v -> menu.getJobs().containsKey(v.id()));
    }

    private ItemStack stackOf(ResourceLocation id) {
        return stacks.computeIfAbsent(id, key -> new ItemStack(BuiltInRegistries.ITEM.get(key)));
    }

    private String nameOf(ResourceLocation id) {
        return stackOf(id).getHoverName().getString();
    }

    private static int subHeaders(JobsPayload.VillagerJobs jobs) {
        boolean daily = false;
        boolean job = false;
        for (NeedInfo need : jobs.needs()) {
            if (need.job()) {
                job = true;
            } else {
                daily = true;
            }
        }
        return (daily ? 1 : 0) + (job ? 1 : 0);
    }

    /** Height of the scrolling area: random, idle and product rows, then the needs section. */
    private static int contentHeight(JobsPayload.VillagerJobs jobs) {
        int height = (jobs.options().size() + 2) * TOP_H;
        if (!jobs.needs().isEmpty()) {
            height += SUPPLY_HEAD_H + subHeaders(jobs) * SUB_HEAD_H + jobs.needs().size() * NEED_H;
        }
        return height + 2;
    }

    private String inputsText(JobOption option) {
        if (option.inputs().isEmpty()) {
            return "Uses: nothing extra";
        }
        List<String> parts = new ArrayList<>();
        for (ItemAmount in : option.inputs()) {
            parts.add(formatAmount(in.amount()) + " " + nameOf(in.item()));
        }
        return "Uses: " + String.join(", ", parts);
    }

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
        if (sel == null) {
            g.drawString(font, "No working villagers", dx + 4, y + 4, PanelText.MUTED, false);
            return;
        }
        JobsPayload.VillagerJobs jobs = menu.getJobs().get(sel.id());
        if (jobs == null) {
            return;
        }
        if (!sel.id().equals(shownFor)) {
            shownFor = sel.id();
            scroll = 0.0;
        }
        boolean idle = JobPlanner.IDLE.equals(jobs.assigned());

        g.drawString(font, PanelText.fit(font, sel.name(), dw - 8), dx + 4, y + 3, PanelText.ACCENT, false);
        String sub = PanelText.professionLabel(sel.professionId()) + "  Lv " + sel.level();
        g.drawString(font, PanelText.fit(font, sub, dw - 8), dx + 4, y + 13, PanelText.TEXT, false);
        boolean building = BuilderJobs.isBuilder(jobs.assigned());
        String current = building ? "Doing: village project"
                : idle ? "Doing: resting (no job)"
                : jobs.assigned() == null ? "Making: random pick"
                : "Making: " + nameOf(jobs.assigned());
        g.drawString(font, PanelText.fit(font, current, dw - 8), dx + 4, y + 24,
                jobs.assigned() == null ? PanelText.MUTED : PanelText.ACCENT, false);

        int top = y + HEADER_H;
        int bottom = y + h - 1;
        int rows = jobs.options().size() + 2;
        scroll = Mth.clamp(scroll, 0.0, Math.max(0, contentHeight(jobs) - (h - HEADER_H)));

        g.enableScissor(dx + 1, top, dx + dw - 1, bottom);
        int oy = top + 1 - (int) scroll;
        for (int i = 0; i < rows; i++) {
            boolean rowHover = mouseX >= dx + 1 && mouseX < dx + dw - 1
                    && mouseY >= Math.max(oy, top) && mouseY < Math.min(oy + TOP_H - 2, bottom);
            JobOption option = i < 2 ? null : jobs.options().get(i - 2);
            boolean locked = option != null && option.tier() > sel.level();
            boolean chosen = i == 0 ? jobs.assigned() == null
                    : i == 1 ? idle
                    : option.item().equals(jobs.assigned());

            int bg = chosen ? 0x663CCB7F
                    : locked ? 0x22FFFFFF
                    : rowHover ? 0x553CCB7F : 0x333CCB7F;
            g.fill(dx + 2, oy, dx + dw - 2, oy + TOP_H - 2, bg);

            int textColor = chosen ? PanelText.ACCENT : PanelText.TEXT;
            if (i == 0) {
                g.drawString(font, "Random pick each day", dx + 6, oy + 2, textColor, false);
                g.drawString(font, PanelText.fit(font, "Any product they have unlocked", dw - 14), dx + 6, oy + 10, PanelText.MUTED, false);
                g.drawString(font, PanelText.fit(font, "Needs: average of those products", dw - 14), dx + 6, oy + 18, PanelText.MUTED, false);
            } else if (i == 1) {
                g.drawString(font, "Idle (no job)", dx + 6, oy + 2, textColor, false);
                g.drawString(font, PanelText.fit(font, "No output, wages or XP", dw - 14), dx + 6, oy + 10, PanelText.MUTED, false);
                g.drawString(font, PanelText.fit(font, "Only needs their every-day items", dw - 14), dx + 6, oy + 18, PanelText.MUTED, false);
            } else {
                ItemStack stack = stackOf(option.item());
                g.renderItem(stack, dx + 4, oy + 5);
                int tx = dx + 24;
                int textW = dw - 30;
                g.drawString(font, PanelText.fit(font, nameOf(option.item()), textW), tx, oy + 2,
                        locked ? PanelText.MUTED : textColor, false);
                String detail = locked
                        ? "Unlocks at level " + option.tier()
                        : String.format(Locale.ROOT, "Tier %d  %.1f/day%s  stock %d",
                                option.tier(), option.yieldPerDay(), levelBonusText(option), option.stock());
                g.drawString(font, PanelText.fit(font, detail, textW), tx, oy + 10,
                        locked ? PanelText.WARN : PanelText.MUTED, false);
                g.drawString(font, PanelText.fit(font, inputsText(option), textW), tx, oy + 18,
                        locked ? PanelText.MUTED : PanelText.WARN, false);
                if (mouseX >= dx + 4 && mouseX < dx + 20
                        && mouseY >= Math.max(oy + 5, top) && mouseY < Math.min(oy + 21, bottom)) {
                    hoverStack = stack;
                }
            }

            if (rowHover && hoverStack.isEmpty()) {
                hoverTip = tooltipFor(i, option, locked, sel);
            }
            oy += TOP_H;
        }

        // What this villager uses up, and whether the village stock covers it
        if (!jobs.needs().isEmpty()) {
            int pct = Math.round(jobs.supply() * 100.0f);
            int supplyColor = jobs.supply() >= 0.999f ? PanelText.ACCENT : jobs.supply() >= 0.5f ? PanelText.WARN : PanelText.BAD;
            String pctText = "supplied " + pct + "%";
            String label = BuilderJobs.isBuilder(jobs.assigned()) ? "Needs (building)"
                    : idle ? "Needs (resting)"
                    : jobs.assigned() == null ? "Needs (random pick)"
                    : "Needs (making " + nameOf(jobs.assigned()) + ")";
            int labelW = dw - 14 - font.width(pctText);
            g.drawString(font, PanelText.fit(font, label, labelW), dx + 6, oy + 2, PanelText.TEXT, false);
            g.drawString(font, pctText, dx + dw - 6 - font.width(pctText), oy + 2, supplyColor, false);
            oy += SUPPLY_HEAD_H;

            Boolean lastKind = null;
            for (NeedInfo need : jobs.needs()) {
                if (lastKind == null || lastKind != need.job()) {
                    lastKind = need.job();
                    g.drawString(font, need.job() ? "While working" : "Every day", dx + 6, oy + 1, PanelText.MUTED, false);
                    oy += SUB_HEAD_H;
                }
                boolean rowHover = mouseX >= dx + 1 && mouseX < dx + dw - 1
                        && mouseY >= Math.max(oy, top) && mouseY < Math.min(oy + NEED_H - 2, bottom);
                boolean lacking = need.fill() < 0.999f;
                g.fill(dx + 2, oy, dx + dw - 2, oy + NEED_H - 2, lacking ? 0x33E5584F : 0x22FFFFFF);

                ItemStack stack = stackOf(need.item());
                g.renderItem(stack, dx + 4, oy + 1);
                int tx = dx + 24;
                int textW = dw - 30;
                g.drawString(font, PanelText.fit(font, nameOf(need.item()), textW), tx, oy + 2, PanelText.TEXT, false);
                String detail = formatAmount(need.amountPerDay()) + "/day  stock " + need.stock()
                        + (lacking ? "  (short)" : "");
                g.drawString(font, PanelText.fit(font, detail, textW), tx, oy + 10,
                        !lacking ? PanelText.MUTED : need.fill() < 0.5f ? PanelText.BAD : PanelText.WARN, false);

                if (mouseX >= dx + 4 && mouseX < dx + 20
                        && mouseY >= Math.max(oy + 1, top) && mouseY < Math.min(oy + 17, bottom)) {
                    hoverStack = stack;
                }
                if (rowHover && hoverStack.isEmpty()) {
                    hoverTip = needTooltip(need, sel);
                }
                oy += NEED_H;
            }
        }
        g.disableScissor();

        int total = contentHeight(jobs);
        if (total > h - HEADER_H) {
            int viewH = h - HEADER_H - 1;
            int trackX = dx + dw - 3;
            g.fill(trackX, top, trackX + 2, top + viewH, 0xFF14181D);
            int thumbH = Math.max(8, Math.round(viewH * (viewH / (float) total)));
            double max = total - (h - HEADER_H);
            int thumbY = top + Math.round((float) (scroll / max) * (viewH - thumbH));
            g.fill(trackX, thumbY, trackX + 2, thumbY + thumbH, 0xFF3CCB7F);
        }
    }

    private static String formatAmount(float amount) {
        if (Math.abs(amount - Math.round(amount)) < 0.005f) {
            return String.valueOf(Math.round(amount));
        }
        String text = String.format(Locale.ROOT, "%.2f", amount);
        while (text.endsWith("0")) {
            text = text.substring(0, text.length() - 1);
        }
        return text;
    }

    private List<Component> tooltipFor(int row, @Nullable JobOption option, boolean locked, VillagerInfo sel) {
        List<Component> tip = new ArrayList<>();
        if (option != null && locked) {
            tip.add(Component.literal("Locked").withStyle(ChatFormatting.RED));
            tip.add(Component.literal("Unlocks when " + sel.name() + " reaches level " + option.tier() + ".")
                    .withStyle(ChatFormatting.GRAY));
        } else {
            tip.add(Component.literal(row == 0 ? "Click: pick a random product each day"
                    : row == 1 ? "Click: rest, no job"
                    : "Click: make this every day").withStyle(ChatFormatting.GREEN));
            tip.add(Component.literal("Shift-click: apply to every " + PanelText.professionLabel(sel.professionId())
                    + " in the village").withStyle(ChatFormatting.GRAY));
        }
        if (option != null && !locked) {
            addYieldBreakdown(tip, option, sel);
        }
        if (option != null) {
            tip.add(Component.literal(option.inputs().isEmpty() ? "Uses nothing extra to make" : "Uses each day it is made:")
                    .withStyle(ChatFormatting.YELLOW));
            for (ItemAmount in : option.inputs()) {
                tip.add(Component.literal("  " + formatAmount(in.amount()) + " x " + nameOf(in.item()))
                        .withStyle(ChatFormatting.GRAY));
            }
        }
        return tip;
    }

    /** " +50% lvl" once the villager has outgrown the product's tier, otherwise nothing. */
    private static String levelBonusText(JobOption option) {
        return option.levelMult() > 1.005f
                ? String.format(Locale.ROOT, "  +%d%% lvl", Math.round((option.levelMult() - 1.0f) * 100.0f))
                : "";
    }

    /** Where the day's output comes from: the recipe, the villager's experience, the biome and the village's comfort. */
    private void addYieldBreakdown(List<Component> tip, JobOption option, VillagerInfo sel) {
        tip.add(Component.literal(String.format(Locale.ROOT, "Makes %.2f a day:", option.yieldPerDay()))
                .withStyle(ChatFormatting.YELLOW));
        tip.add(Component.literal("  Recipe: " + formatAmount(option.baseAmount())).withStyle(ChatFormatting.GRAY));
        if (Math.abs(option.levelMult() - 1.0f) > 0.005f) {
            tip.add(factorLine("Experience", option.levelMult(),
                    "level " + sel.level() + " vs tier " + option.tier()));
        }
        if (Math.abs(option.biomeMult() - 1.0f) > 0.005f) {
            tip.add(factorLine("Biome", option.biomeMult(), option.biomeMult() > 1.0f ? "plentiful here" : "scarce here"));
        }
        float known = option.baseAmount() * option.levelMult() * option.biomeMult();
        float comfort = known > 0.0f ? option.yieldPerDay() / known : 1.0f;
        if (Math.abs(comfort - 1.0f) > 0.005f) {
            tip.add(factorLine("Village comfort", comfort, ""));
        }
    }

    private static Component factorLine(String label, float factor, String note) {
        String text = String.format(Locale.ROOT, "  %s x%.2f", label, factor) + (note.isEmpty() ? "" : " (" + note + ")");
        return Component.literal(text).withStyle(factor >= 1.0f ? ChatFormatting.GREEN : ChatFormatting.RED);
    }

    private List<Component> needTooltip(NeedInfo need, VillagerInfo sel) {
        List<Component> tip = new ArrayList<>();
        tip.add(Component.literal(need.job() ? "Used up on days " + sel.name() + " is working"
                : "Used up every day by " + sel.name()).withStyle(ChatFormatting.YELLOW));
        tip.add(Component.literal("Taken from the village stock, which every villager shares.")
                .withStyle(ChatFormatting.GRAY));
        tip.add(Component.literal("The less of this is covered, the less often they work,")
                .withStyle(ChatFormatting.GRAY));
        tip.add(Component.literal("and the less they earn and learn each day.").withStyle(ChatFormatting.GRAY));
        tip.add(Component.literal("Sell it to the market to keep them supplied.").withStyle(ChatFormatting.GRAY));
        return tip;
    }

    void renderTooltip(GuiGraphics g, int mouseX, int mouseY) {
        if (!hoverStack.isEmpty()) {
            g.renderTooltip(font, hoverStack, mouseX, mouseY);
        } else if (hoverTip != null) {
            g.renderComponentTooltip(font, hoverTip, mouseX, mouseY);
        }
    }

    boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        if (list.mouseClicked(mouseX, mouseY)) {
            return true;
        }
        VillagerInfo sel = list.selectedInfo();
        int dx = px + RosterList.WIDTH + 4;
        int dw = pw - RosterList.WIDTH - 4;
        int top = py + HEADER_H;
        if (sel == null || mouseX < dx || mouseX >= dx + dw || mouseY < top || mouseY >= py + ph) {
            return false;
        }
        JobsPayload.VillagerJobs jobs = menu.getJobs().get(sel.id());
        if (jobs == null) {
            return true;
        }
        // Only the rows at the top are clickable; the needs section below is read-only
        int idx = (int) ((mouseY - top - 1 + scroll) / TOP_H);
        if (idx < 0 || idx > jobs.options().size() + 1) {
            return true;
        }
        String item = "";
        if (idx == 1) {
            item = JobPlanner.IDLE.toString();
        } else if (idx > 1) {
            JobOption option = jobs.options().get(idx - 2);
            if (option.tier() > sel.level()) {
                return true;   // still locked
            }
            item = option.item().toString();
        }
        PacketDistributor.sendToServer(new SetJobPayload(sel.id(), item, Screen.hasShiftDown()));
        return true;
    }

    boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (list.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        VillagerInfo sel = list.selectedInfo();
        int dx = px + RosterList.WIDTH + 4;
        if (sel != null && mouseX >= dx && mouseX < px + pw && mouseY >= py + HEADER_H && mouseY < py + ph) {
            JobsPayload.VillagerJobs jobs = menu.getJobs().get(sel.id());
            int content = jobs != null ? contentHeight(jobs) : 0;
            double max = Math.max(0, content - (ph - HEADER_H));
            scroll = Mth.clamp(scroll - scrollY * TOP_H, 0.0, max);
            return true;
        }
        return false;
    }
}
