package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.VillagerProfiler;
import com.create.EmeraldTycoon.menu.VillagerMenu;
import com.create.EmeraldTycoon.network.ManagementActionPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Locale;

/** The screen that opens when a villager is right-clicked: a Comfort tab and a Requests tab. */
public class VillagerScreen extends AbstractContainerScreen<VillagerMenu> {

    private enum Tab {
        COMFORT(VillagerMenu.TAB_COMFORT, "Comfort"),
        REQUESTS(VillagerMenu.TAB_REQUESTS, "Requests");

        final int index;
        final String label;

        Tab(int index, String label) {
            this.index = index;
            this.label = label;
        }
    }

    private static final int PANEL_BG = 0xEE121417;
    private static final int PANEL_BORDER = 0xFF2E8B57;

    private static final int CONTENT_X = 8;
    private static final int CONTENT_Y = 58;
    private static final int CONTENT_W = 240;
    private static final int CONTENT_H = 166;

    private final Inventory playerInventory;
    private final Button[] tabButtons = new Button[Tab.values().length];
    private Tab activeTab = Tab.COMFORT;

    private ComfortPanel comfortPanel;
    private RequestsPanel requestsPanel;
    private int refreshTicks = 0;

    public VillagerScreen(VillagerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.playerInventory = inventory;
        this.imageWidth = 256;
        this.imageHeight = 244;
        this.titleLabelX = 8;
        this.titleLabelY = 6;
    }

    @Override
    protected void init() {
        super.init();
        if (comfortPanel == null) {
            comfortPanel = new ComfortPanel(this.font, this.menu);
            requestsPanel = new RequestsPanel(this.font, this.menu, this.playerInventory);
        }
        for (Tab tab : Tab.values()) {
            tabButtons[tab.ordinal()] = addRenderableWidget(
                    Button.builder(Component.literal(tab.label), btn -> selectTab(tab))
                            .bounds(this.leftPos + 8 + tab.ordinal() * 60, this.topPos + 18, 58, 14)
                            .build());
        }
        applyTabButtonState();
    }

    private void selectTab(Tab tab) {
        this.activeTab = tab;
        this.refreshTicks = 0;
        this.menu.setActiveTab(tab.index);
        applyTabButtonState();
        PacketDistributor.sendToServer(new ManagementActionPayload(
                ManagementActionPayload.ActionType.SELECT_TAB, tab.index, ManagementActionPayload.NO_SUBJECT));
    }

    private void applyTabButtonState() {
        for (Tab tab : Tab.values()) {
            Button button = tabButtons[tab.ordinal()];
            if (button != null) {
                button.active = (tab != activeTab);
            }
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (++refreshTicks >= 40) {
            refreshTicks = 0;
            PacketDistributor.sendToServer(new ManagementActionPayload(
                    ManagementActionPayload.ActionType.REFRESH, activeTab.index, ManagementActionPayload.NO_SUBJECT));
        }
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;
        g.fill(x, y, x + this.imageWidth, y + this.imageHeight, PANEL_BG);
        g.renderOutline(x, y, this.imageWidth, this.imageHeight, PANEL_BORDER);
        g.renderOutline(x + 1, y + 1, this.imageWidth - 2, this.imageHeight - 2, 0x403CCB7F);

        VillagerProfiler.Profile p = this.menu.getProfile();
        String who = p == null ? "" : p.name() + "  -  " + PanelText.professionLabel(p.professionId()) + " Lv " + p.level();
        g.drawString(this.font, PanelText.fit(this.font, who, this.imageWidth - 16), x + 8, y + 36,
                this.menu.isLinked() ? PanelText.ACCENT : PanelText.WARN, false);
        String village = String.format(Locale.ROOT, "%s  [%s]  Village comfort %.2fx",
                this.menu.getVillageName(), this.menu.getMoodName(), this.menu.getComfort());
        g.drawString(this.font, PanelText.fit(this.font, village, this.imageWidth - 16), x + 8, y + 46,
                PanelText.MUTED, false);

        int cx = x + CONTENT_X;
        int cy = y + CONTENT_Y;
        switch (activeTab) {
            case COMFORT -> comfortPanel.render(g, cx, cy, CONTENT_W, CONTENT_H, mouseX, mouseY);
            case REQUESTS -> requestsPanel.render(g, cx, cy, CONTENT_W, CONTENT_H, mouseX, mouseY);
        }

        String status = this.menu.getStatusMessage();
        if (status != null && !status.isBlank()) {
            g.drawString(this.font, PanelText.fit(this.font, status, this.imageWidth - 16), x + 8,
                    y + this.imageHeight - 14, PanelText.MUTED, false);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(this.font, this.title, this.titleLabelX, this.titleLabelY, 0x404040, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        if (activeTab == Tab.REQUESTS) {
            requestsPanel.renderTooltip(g, mouseX, mouseY);
        }
        renderTooltip(g, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        boolean handled = activeTab == Tab.REQUESTS && requestsPanel.mouseClicked(mouseX, mouseY, button);
        return handled || super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        boolean handled = switch (activeTab) {
            case COMFORT -> comfortPanel.mouseScrolled(mouseX, mouseY, scrollY);
            case REQUESTS -> requestsPanel.mouseScrolled(mouseX, mouseY, scrollY);
        };
        return handled || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }
}
