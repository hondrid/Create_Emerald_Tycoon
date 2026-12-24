package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.menu.ProjectMenu;
import com.create.EmeraldTycoon.network.ProjectActionPayload;
import com.create.EmeraldTycoon.network.ProjectSyncPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.UUID;

/** Project Block screen: priority queue, builder assignment and materials. */
public class ProjectScreen extends AbstractContainerScreen<ProjectMenu> {
    private static final int LIST_Y = 48;
    private static final int QUEUE_ROW = 10;
    private static final int BUILDER_ROW = 12;
    private static final int BUILDER_ROWS = 15;
    private static final int MATERIAL_Y = 74;
    private static final int MATERIAL_ROW = 18;
    private static final int MATERIAL_ROWS = 8;
    private static final int NEED_RIGHT = 182;
    private static final int STOCK_RIGHT = 238;

    private Button queueTab;
    private Button buildersTab;
    private Button materialsTab;
    private int materialScroll = 0;
    private int tab = ProjectMenu.TAB_QUEUE;
    private UUID selected;
    private int scroll = 0;

    public ProjectScreen(ProjectMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 248;
        this.imageHeight = 244;
    }

    @Override
    protected void init() {
        super.init();
        queueTab = addRenderableWidget(Button.builder(Component.literal("Projects"),
                b -> selectTab(ProjectMenu.TAB_QUEUE)).bounds(leftPos + 8, topPos + 18, 60, 14).build());
        buildersTab = addRenderableWidget(Button.builder(Component.literal("Builders"),
                b -> selectTab(ProjectMenu.TAB_BUILDERS)).bounds(leftPos + 70, topPos + 18, 60, 14).build());
        materialsTab = addRenderableWidget(Button.builder(Component.literal("Materials"),
                b -> selectTab(ProjectMenu.TAB_MATERIALS)).bounds(leftPos + 132, topPos + 18, 60, 14).build());
        selectTab(tab);
    }

    private void selectTab(int next) {
        tab = next;
        menu.setTab(next);
        queueTab.active = next != ProjectMenu.TAB_QUEUE;
        buildersTab.active = next != ProjectMenu.TAB_BUILDERS;
        materialsTab.active = next != ProjectMenu.TAB_MATERIALS;
        materialScroll = 0;
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        g.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xEE121417);
        g.renderOutline(leftPos, topPos, imageWidth, imageHeight, 0xFF2E8B57);
        for (Slot slot : menu.slots) {
            if (!slot.isActive()) continue;
            g.fill(leftPos + slot.x - 1, topPos + slot.y - 1, leftPos + slot.x + 17, topPos + slot.y + 17, 0xFF3A424D);
            g.fill(leftPos + slot.x, topPos + slot.y, leftPos + slot.x + 16, topPos + slot.y + 16, 0xFF1B1F24);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, 8, 6, 0x5CE69A, false);
        ProjectSyncPayload view = menu.view();
        if (view == null) return;
        line(g, view.header(), 8, 36, imageWidth - 16, PanelText.MUTED);
        if (tab == ProjectMenu.TAB_QUEUE) {
            renderQueue(g, view);
        } else if (tab == ProjectMenu.TAB_BUILDERS) {
            renderBuilders(g, view);
        } else {
            renderMaterials(g, view);
        }
    }

    private void renderQueue(GuiGraphics g, ProjectSyncPayload view) {
        ProjectSyncPayload.ProjectView chosen = null;
        for (int i = 0; i < view.projects().size(); i++) {
            ProjectSyncPayload.ProjectView p = view.projects().get(i);
            int y = LIST_Y + i * QUEUE_ROW;
            boolean isChosen = p == shownProject(view);
            if (isChosen) chosen = p;
            int percent = p.total() == 0 ? 0 : p.placed() * 100 / p.total();
            line(g, (i + 1) + ". " + p.name() + (p.complete() ? "  done" : "  " + percent + "%"), 8, y, 188,
                    isChosen ? PanelText.ACCENT : PanelText.TEXT);
            g.drawString(font, "▲", 204, y, PanelText.MUTED, false);
            g.drawString(font, "▼", 218, y, PanelText.MUTED, false);
            g.drawString(font, "✕", 232, y, PanelText.WARN, false);
        }
        if (view.projects().isEmpty()) {
            line(g, "Put a positioned schematic in the slot below.", 8, LIST_Y, imageWidth - 16, PanelText.MUTED);
        }
        String status = "";
        if (chosen != null && !chosen.complete()) {
            long lacking = chosen.materials().stream().filter(m -> m.need() > m.have()).count();
            status = lacking == 0 ? "Materials are all in stock"
                    : "Short of " + lacking + (lacking == 1 ? " material" : " materials") + " (see Materials)";
        }
        line(g, status, 8, 140, 210, PanelText.TEXT);
        String detail = chosen != null && !chosen.complete() && chosen.obstructed() > 0
                ? chosen.obstructed() + " spots are blocked by other blocks" : view.message();
        line(g, detail, 8, 151, 210, PanelText.WARN);
    }

    /** The project picked on the Projects tab, otherwise the first one still being built. */
    private ProjectSyncPayload.ProjectView shownProject(ProjectSyncPayload view) {
        for (ProjectSyncPayload.ProjectView p : view.projects()) {
            if (p.id().equals(selected)) return p;
        }
        for (ProjectSyncPayload.ProjectView p : view.projects()) {
            if (!p.complete()) return p;
        }
        return view.projects().isEmpty() ? null : view.projects().get(0);
    }

    private void renderMaterials(GuiGraphics g, ProjectSyncPayload view) {
        ProjectSyncPayload.ProjectView project = shownProject(view);
        if (project == null) {
            line(g, "No projects queued.", 8, LIST_Y, imageWidth - 16, PanelText.MUTED);
            return;
        }
        line(g, project.name(), 8, LIST_Y, imageWidth - 16, PanelText.ACCENT);
        if (project.materials().isEmpty()) {
            line(g, project.complete() ? "Finished." : "Nothing left to gather.", 8, MATERIAL_Y,
                    imageWidth - 16, PanelText.MUTED);
            return;
        }
        rightAligned(g, "Needed", NEED_RIGHT, 62, PanelText.MUTED);
        rightAligned(g, "In stock", STOCK_RIGHT, 62, PanelText.MUTED);
        g.fill(8, 71, imageWidth - 8, 72, 0xFF3A424D);

        materialScroll = Math.max(0, Math.min(materialScroll, project.materials().size() - MATERIAL_ROWS));
        for (int row = 0; row < MATERIAL_ROWS && row + materialScroll < project.materials().size(); row++) {
            ProjectSyncPayload.MaterialView m = project.materials().get(row + materialScroll);
            int y = MATERIAL_Y + row * MATERIAL_ROW;
            if (row % 2 == 1) g.fill(6, y - 1, imageWidth - 6, y + 17, 0x18FFFFFF);
            ItemStack stack = new ItemStack(BuiltInRegistries.ITEM.get(m.item()));
            g.renderItem(stack, 8, y);
            line(g, stack.getHoverName().getString(), 28, y + 4, 116, PanelText.TEXT);
            rightAligned(g, String.valueOf(m.need()), NEED_RIGHT, y + 4, PanelText.TEXT);
            rightAligned(g, String.valueOf(m.have()), STOCK_RIGHT, y + 4,
                    m.have() >= m.need() ? PanelText.ACCENT : PanelText.WARN);
        }
        int hidden = project.materials().size() - MATERIAL_ROWS;
        if (hidden > 0) {
            line(g, "Scroll for more", 8, 224, imageWidth - 16, PanelText.MUTED);
        }
    }

    private void rightAligned(GuiGraphics g, String text, int right, int y, int color) {
        g.drawString(font, text, right - font.width(text), y, color, false);
    }

    private void renderBuilders(GuiGraphics g, ProjectSyncPayload view) {
        scroll = Math.max(0, Math.min(scroll, view.villagers().size() - BUILDER_ROWS));
        for (int row = 0; row < BUILDER_ROWS && row + scroll < view.villagers().size(); row++) {
            ProjectSyncPayload.VillagerView v = view.villagers().get(row + scroll);
            int y = LIST_Y + row * BUILDER_ROW;
            String mark = v.assigned() == 1 ? "[x] " : v.assigned() == 2 ? "[-] " : "[ ] ";
            line(g, mark + v.name() + "  " + PanelText.professionLabel(v.profession()), 8, y, imageWidth - 16,
                    v.assigned() == 1 ? PanelText.ACCENT : v.assigned() == 2 ? PanelText.MUTED : PanelText.TEXT);
        }
        line(g, view.message(), 8, 231, imageWidth - 16, PanelText.WARN);
    }

    private void line(GuiGraphics g, String text, int x, int y, int width, int color) {
        g.drawString(font, PanelText.fit(font, text, width), x, y, color, false);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        ProjectSyncPayload view = menu.view();
        double x = mouseX - leftPos;
        double y = mouseY - topPos;
        if (view != null && button == 0 && x >= 4 && x < imageWidth - 4 && y >= LIST_Y) {
            if (tab == ProjectMenu.TAB_QUEUE) {
                int row = (int) (y - LIST_Y) / QUEUE_ROW;
                if (row < view.projects().size()) {
                    UUID id = view.projects().get(row).id();
                    selected = id;
                    if (x >= 202 && x < 216) send(0, id);
                    else if (x >= 216 && x < 230) send(1, id);
                    else if (x >= 230) send(2, id);
                    return true;
                }
            } else if (tab == ProjectMenu.TAB_BUILDERS) {
                int row = (int) (y - LIST_Y) / BUILDER_ROW;
                if (row < BUILDER_ROWS && row + scroll < view.villagers().size()) {
                    send(3, view.villagers().get(row + scroll).id());
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    private void send(int action, UUID subject) {
        PacketDistributor.sendToServer(new ProjectActionPayload(action, subject));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (tab == ProjectMenu.TAB_BUILDERS) {
            scroll -= (int) Math.signum(scrollY);
            return true;
        }
        if (tab == ProjectMenu.TAB_MATERIALS) {
            materialScroll -= (int) Math.signum(scrollY);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        renderTooltip(g, mouseX, mouseY);
    }
}
