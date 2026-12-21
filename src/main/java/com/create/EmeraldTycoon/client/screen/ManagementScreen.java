package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import com.create.EmeraldTycoon.network.ManagementActionPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Locale;

/** Village Management screen: Chronicle, Trades, Jobs and Requests tabs over a shared village summary. */
public class ManagementScreen extends AbstractContainerScreen<ManagementMenu> {

    private enum Tab {
        LOG(ManagementMenu.TAB_LOG, "Chronicle"),
        TRADES(ManagementMenu.TAB_TRADES, "Trades"),
        JOBS(ManagementMenu.TAB_JOBS, "Jobs"),
        REQUESTS(ManagementMenu.TAB_REQUESTS, "Requests");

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
    private Tab activeTab = Tab.LOG;

    private VillagerLogPanel logPanel;
    private VillagerPanel tradesPanel;
    private JobsPanel jobsPanel;
    private RequestsPanel requestsPanel;
    private int refreshTicks = 0;

    public ManagementScreen(ManagementMenu menu, Inventory inventory, Component title) {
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
        if (logPanel == null) {
            logPanel = new VillagerLogPanel(this.font, this.menu);
            tradesPanel = new VillagerPanel(this.font, this.menu, this.playerInventory);
            jobsPanel = new JobsPanel(this.font, this.menu);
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
        int interval = activeTab == Tab.TRADES ? 20 : activeTab == Tab.REQUESTS ? 40 : 60;
        if (++refreshTicks >= interval) {
            refreshTicks = 0;
            PacketDistributor.sendToServer(new ManagementActionPayload(
                    ManagementActionPayload.ActionType.REFRESH, activeTab.index, ManagementActionPayload.NO_SUBJECT));
        }
        if (activeTab == Tab.LOG && logPanel != null) {
            logPanel.tick();
        } else if (activeTab == Tab.REQUESTS && requestsPanel != null) {
            requestsPanel.tick();
        }
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;
        g.fill(x, y, x + this.imageWidth, y + this.imageHeight, PANEL_BG);
        g.renderOutline(x, y, this.imageWidth, this.imageHeight, PANEL_BORDER);
        g.renderOutline(x + 1, y + 1, this.imageWidth - 2, this.imageHeight - 2, 0x403CCB7F);

        // Village summary
        boolean calm = !this.menu.isExportsBlocked();
        String top = this.menu.getVillageName() + "  [" + this.menu.getMoodName() + "]";
        g.drawString(this.font, PanelText.fit(this.font, top, this.imageWidth - 16), x + 8, y + 36,
                this.menu.isLinked() ? (calm ? PanelText.ACCENT : PanelText.WARN) : PanelText.WARN, false);
        String stats = String.format(Locale.ROOT, "Pop %d  Beds %d  Comfort %.2fx  Bank %s",
                this.menu.getVillagerCount(), this.menu.getBedCount(), this.menu.getComfort(),
                GeneralMarketMenu.formatFragments(this.menu.getFragments()));
        g.drawString(this.font, PanelText.fit(this.font, stats, this.imageWidth - 16), x + 8, y + 46,
                PanelText.MUTED, false);

        int cx = x + CONTENT_X;
        int cy = y + CONTENT_Y;
        switch (activeTab) {
            case LOG -> logPanel.render(g, cx, cy, CONTENT_W, CONTENT_H, mouseX, mouseY);
            case TRADES -> tradesPanel.render(g, cx, cy, CONTENT_W, CONTENT_H, mouseX, mouseY);
            case JOBS -> jobsPanel.render(g, cx, cy, CONTENT_W, CONTENT_H, mouseX, mouseY);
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
        switch (activeTab) {
            case TRADES -> tradesPanel.renderTooltip(g, mouseX, mouseY);
            case JOBS -> jobsPanel.renderTooltip(g, mouseX, mouseY);
            case REQUESTS -> requestsPanel.renderTooltip(g, mouseX, mouseY);
            default -> { }
        }
        renderTooltip(g, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        boolean handled = switch (activeTab) {
            case LOG -> logPanel.mouseClicked(mouseX, mouseY, button);
            case TRADES -> tradesPanel.mouseClicked(mouseX, mouseY, button);
            case JOBS -> jobsPanel.mouseClicked(mouseX, mouseY, button);
            case REQUESTS -> requestsPanel.mouseClicked(mouseX, mouseY, button);
        };
        return handled || super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        boolean handled = switch (activeTab) {
            case LOG -> logPanel.mouseScrolled(mouseX, mouseY, scrollY);
            case TRADES -> tradesPanel.mouseScrolled(mouseX, mouseY, scrollY);
            case JOBS -> jobsPanel.mouseScrolled(mouseX, mouseY, scrollY);
            case REQUESTS -> requestsPanel.mouseScrolled(mouseX, mouseY, scrollY);
        };
        return handled || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    /** The Requests search box takes keystrokes while it has focus (so typing "e" doesn't close the screen). */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (activeTab == Tab.REQUESTS && requestsPanel.keyPressed(keyCode, scanCode, modifiers)) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (activeTab == Tab.REQUESTS && requestsPanel.charTyped(codePoint, modifiers)) {
            return true;
        }
        return super.charTyped(codePoint, modifiers);
    }
}
