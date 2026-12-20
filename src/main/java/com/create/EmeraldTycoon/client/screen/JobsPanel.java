package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.VillagerRoster.VillagerInfo;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import com.create.EmeraldTycoon.network.JobsPayload;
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
 * Jobs tab: pick what each working villager produces every day, from the profession's list.
 * Tiers the villager has not reached are shown locked. Shift-click applies the choice to every
 * villager of the same profession in the village. Below the products it lists what the villager
 * uses up each day and whether the village stock covers it.
 */
final class JobsPanel {
    private static final int HEADER_H = 40;
    private static final int ROW_H = 20;
    private static final int NEEDS_HEAD_H = 12;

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

    /** Total height of the scrolling area: product rows, then the needs header and rows. */
    private static int contentHeight(JobsPayload.VillagerJobs jobs) {
        int height = (jobs.options().size() + 1) * ROW_H;
        if (!jobs.needs().isEmpty()) {
            height += NEEDS_HEAD_H + jobs.needs().size() * ROW_H;
        }
        return height + 2;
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

        g.drawString(font, PanelText.fit(font, sel.name(), dw - 8), dx + 4, y + 3, PanelText.ACCENT, false);
        String sub = PanelText.professionLabel(sel.professionId()) + "  Lv " + sel.level();
        g.drawString(font, PanelText.fit(font, sub, dw - 8), dx + 4, y + 13, PanelText.TEXT, false);
        String current = jobs.assigned() == null ? "Making: random pick" : "Making: " + nameOf(jobs.assigned());
        g.drawString(font, PanelText.fit(font, current, dw - 8), dx + 4, y + 24,
                jobs.assigned() == null ? PanelText.MUTED : PanelText.ACCENT, false);

        int top = y + HEADER_H;
        int bottom = y + h - 1;
        int rows = jobs.options().size() + 1;
        scroll = Mth.clamp(scroll, 0.0, Math.max(0, contentHeight(jobs) - (h - HEADER_H)));

        g.enableScissor(dx + 1, top, dx + dw - 1, bottom);
        int oy = top + 1 - (int) scroll;
        for (int i = 0; i < rows; i++) {
            boolean rowHover = mouseX >= dx + 1 && mouseX < dx + dw - 1
                    && mouseY >= Math.max(oy, top) && mouseY < Math.min(oy + ROW_H - 2, bottom);
            JobOption option = i == 0 ? null : jobs.options().get(i - 1);
            boolean locked = option != null && option.tier() > sel.level();
            boolean chosen = option == null ? jobs.assigned() == null : option.item().equals(jobs.assigned());

            int bg = chosen ? 0x663CCB7F
                    : locked ? 0x22FFFFFF
                    : rowHover ? 0x553CCB7F : 0x333CCB7F;
            g.fill(dx + 2, oy, dx + dw - 2, oy + ROW_H - 2, bg);

            if (option == null) {
                g.drawString(font, "Random pick each day", dx + 6, oy + 2, chosen ? PanelText.ACCENT : PanelText.TEXT, false);
                g.drawString(font, PanelText.fit(font, "Any item they have unlocked", dw - 14), dx + 6, oy + 10, PanelText.MUTED, false);
            } else {
                ItemStack stack = stackOf(option.item());
                g.renderItem(stack, dx + 4, oy + 1);
                int tx = dx + 24;
                int textW = dw - 30;
                g.drawString(font, PanelText.fit(font, nameOf(option.item()), textW), tx, oy + 2,
                        locked ? PanelText.MUTED : chosen ? PanelText.ACCENT : PanelText.TEXT, false);
                String detail = locked
                        ? "Unlocks at level " + option.tier()
                        : String.format(Locale.ROOT, "Tier %d  %.1f/day  stock %d", option.tier(), option.yieldPerDay(), option.stock());
                g.drawString(font, PanelText.fit(font, detail, textW), tx, oy + 10,
                        locked ? PanelText.WARN : PanelText.MUTED, false);
                if (mouseX >= dx + 4 && mouseX < dx + 20
                        && mouseY >= Math.max(oy + 1, top) && mouseY < Math.min(oy + 17, bottom)) {
                    hoverStack = stack;
                }
            }

            if (rowHover && hoverStack.isEmpty()) {
                hoverTip = tooltipFor(option, locked, sel);
            }
            oy += ROW_H;
        }

        // What this villager uses up every day, and whether the village stock covers it
        if (!jobs.needs().isEmpty()) {
            int pct = Math.round(jobs.supply() * 100.0f);
            int supplyColor = jobs.supply() >= 0.999f ? PanelText.ACCENT : jobs.supply() >= 0.5f ? PanelText.WARN : PanelText.BAD;
            g.drawString(font, PanelText.fit(font, "Needs each day  (supplied " + pct + "%)", dw - 12),
                    dx + 6, oy + 2, supplyColor, false);
            oy += NEEDS_HEAD_H;

            for (NeedInfo need : jobs.needs()) {
                boolean rowHover = mouseX >= dx + 1 && mouseX < dx + dw - 1
                        && mouseY >= Math.max(oy, top) && mouseY < Math.min(oy + ROW_H - 2, bottom);
                boolean lacking = need.fill() < 0.999f;
                g.fill(dx + 2, oy, dx + dw - 2, oy + ROW_H - 2, lacking ? 0x33E5584F : 0x22FFFFFF);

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
                    hoverTip = needTooltip(sel);
                }
                oy += ROW_H;
            }
        }
        g.disableScissor();

        if (contentHeight(jobs) > h - HEADER_H) {
            int viewH = h - HEADER_H - 1;
            int total = contentHeight(jobs);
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

    private List<Component> tooltipFor(@Nullable JobOption option, boolean locked, VillagerInfo sel) {
        List<Component> tip = new ArrayList<>();
        if (locked) {
            tip.add(Component.literal("Locked").withStyle(ChatFormatting.RED));
            tip.add(Component.literal("Unlocks when " + sel.name() + " reaches level " + option.tier() + ".")
                    .withStyle(ChatFormatting.GRAY));
            return tip;
        }
        tip.add(Component.literal(option == null ? "Click: go back to a random pick" : "Click: make this every day")
                .withStyle(ChatFormatting.GREEN));
        tip.add(Component.literal("Shift-click: apply to every " + PanelText.professionLabel(sel.professionId())
                + " in the village").withStyle(ChatFormatting.GRAY));
        return tip;
    }

    private List<Component> needTooltip(VillagerInfo sel) {
        List<Component> tip = new ArrayList<>();
        tip.add(Component.literal("Used up every day by " + sel.name()).withStyle(ChatFormatting.YELLOW));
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

    private String nameOf(ResourceLocation id) {
        return stackOf(id).getHoverName().getString();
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
        // Only the product rows at the top are clickable; the needs section below is read-only
        int idx = (int) ((mouseY - top - 1 + scroll) / ROW_H);
        if (idx < 0 || idx > jobs.options().size()) {
            return true;
        }
        String item = "";
        if (idx > 0) {
            JobOption option = jobs.options().get(idx - 1);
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
            scroll = Mth.clamp(scroll - scrollY * ROW_H, 0.0, max);
            return true;
        }
        return false;
    }
}
