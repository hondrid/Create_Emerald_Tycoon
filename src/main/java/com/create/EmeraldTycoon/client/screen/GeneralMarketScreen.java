package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.network.GeneralMarketActionPayload;
import com.create.EmeraldTycoon.network.MarketScrollPayload;
import com.create.EmeraldTycoon.network.OpenDenominationsPayload;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class GeneralMarketScreen extends AbstractContainerScreen<GeneralMarketMenu> {

    private enum Tab {
        MARKET(GeneralMarketMenu.TAB_MARKET),
        TRADES(GeneralMarketMenu.TAB_TRADES),
        STATS(GeneralMarketMenu.TAB_STATS),
        DENOM(GeneralMarketMenu.TAB_DENOM);

        final int index;

        Tab(int index) {
            this.index = index;
        }
    }

    private static final int PANEL_BG = 0xEE121417;
    private static final int PANEL_BORDER = 0xFF2E8B57;
    private static final int SLOT_BG = 0xFF1B1F24;
    private static final int SLOT_BORDER = 0xFF3A424D;
    private static final int SLOT_HOVER = 0x443CCB7F;
    private static final int SCROLL_TRACK = 0xFF14181D;
    private static final int SCROLL_THUMB = 0xFF3CCB7F;
    private static final int TEXT_PRIMARY = 0xF0F4F8;
    private static final int TEXT_ACCENT = 0x5CE69A;
    private static final int TEXT_BUY_TAG = 0x56CCF2;
    private static final int TEXT_MUTED = 0x9AA5B1;
    private static final int TEXT_WARN = 0xF59E0B;

    private static final int LINE_HEIGHT = 10;
    private static final int SCROLL_BAR_W = 6;
    private static final int GRID_PIXEL_H = GeneralMarketMenu.GRID_ROWS * 18; // 36px
    private static final int V_SCROLL_BAR_W = 5;
    private static final int H_SCROLL_BAR_H = 4;

    private final Inventory playerInventory;
    private Tab activeTab = Tab.MARKET;

    private Button marketTabButton;
    private Button tradesTabButton;
    private Button statsTabButton;
    private Button denomTabButton;

    // Independent scroll state for Village Selling (top 9x2) & Village Buying (bottom 9x2)
    private int clientSellRowOffset = 0;
    private int clientBuyRowOffset = 0;
    private boolean draggingSellScroll = false;
    private boolean draggingBuyScroll = false;

    // Stats tab scroll state
    private double statsVerticalScroll = 0.0;
    private double statsHorizontalScroll = 0.0;
    private boolean draggingVerticalBar = false;
    private boolean draggingHorizontalBar = false;

    private long lastQuoteRequestMs = 0L;

    private VillagerPanel tradesPanel;
    private int tradesRefreshTicks = 0;

    public GeneralMarketScreen(GeneralMarketMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);

        this.playerInventory = playerInventory;
        this.imageWidth = 192;
        this.imageHeight = 232;
        this.titleLabelX = 12;
        this.titleLabelY = 8;
        this.inventoryLabelX = 12;
        this.inventoryLabelY = 136;
    }

    @Override
    protected void init() {
        super.init();

        int tabY = this.topPos + 20;
        int startX = this.leftPos + 12;
        int btnW = 40;
        int gap = 2;

        this.marketTabButton = this.addRenderableWidget(
                Button.builder(Component.literal("Market"), btn -> selectTab(Tab.MARKET))
                        .bounds(startX, tabY, btnW, 14)
                        .build()
        );

        this.tradesTabButton = this.addRenderableWidget(
                Button.builder(Component.literal("Trades"), btn -> selectTab(Tab.TRADES))
                        .bounds(startX + (btnW + gap), tabY, btnW, 14)
                        .build()
        );

        this.statsTabButton = this.addRenderableWidget(
                Button.builder(Component.literal("Stats"), btn -> selectTab(Tab.STATS))
                        .bounds(startX + (btnW + gap) * 2, tabY, btnW, 14)
                        .build()
        );

        this.denomTabButton = this.addRenderableWidget(
                Button.builder(Component.literal("Denom"), btn -> selectTab(Tab.DENOM))
                        .bounds(startX + (btnW + gap) * 3, tabY, btnW, 14)
                        .build()
        );

        if (this.tradesPanel == null) {
            this.tradesPanel = new VillagerPanel(this.font, this.menu, this.playerInventory);
        }

        applyTabButtonState();
    }

    private void selectTab(Tab tab) {
        if (tab == Tab.DENOM) {
            if (this.minecraft != null && this.minecraft.player != null) {
                PacketDistributor.sendToServer(new OpenDenominationsPayload(this.menu.getMarketPos()));
            }
            return;
        }

        this.activeTab = tab;
        if (tab == Tab.STATS) {
            this.statsVerticalScroll = 0.0;
            this.statsHorizontalScroll = 0.0;
        }
        this.menu.setActiveTab(tab.index);
        applyTabButtonState();

        PacketDistributor.sendToServer(new GeneralMarketActionPayload(
                menu.getMarketPos(),
                GeneralMarketActionPayload.ActionType.SELECT_TAB,
                tab.index
        ));
    }

    private void applyTabButtonState() {
        boolean isMarket = (this.activeTab == Tab.MARKET);
        this.menu.setMarketSlotsActive(isMarket);

        if (this.marketTabButton != null) {
            this.marketTabButton.active = (this.activeTab != Tab.MARKET);
        }
        if (this.tradesTabButton != null) {
            this.tradesTabButton.active = (this.activeTab != Tab.TRADES);
        }
        if (this.statsTabButton != null) {
            this.statsTabButton.active = (this.activeTab != Tab.STATS);
        }
        if (this.denomTabButton != null) {
            this.denomTabButton.active = true;
        }
    }

    private int sellingBoxX() {
        return this.leftPos + GeneralMarketMenu.SELLING_GRID_X - 1;
    }

    private int sellingBoxY() {
        return this.topPos + GeneralMarketMenu.SELLING_GRID_Y - 1;
    }

    private int buyingBoxX() {
        return this.leftPos + GeneralMarketMenu.BUYING_GRID_X - 1;
    }

    private int buyingBoxY() {
        return this.topPos + GeneralMarketMenu.BUYING_GRID_Y - 1;
    }

    private int sellScrollBarX() {
        return sellingBoxX() + GeneralMarketMenu.GRID_COLS * 18 + 2;
    }

    private int buyScrollBarX() {
        return buyingBoxX() + GeneralMarketMenu.GRID_COLS * 18 + 2;
    }

    private int statsBoxX() {
        return this.leftPos + 12;
    }

    private int statsBoxY() {
        return this.topPos + 47;
    }

    private int statsBoxW() {
        return this.imageWidth - 24;
    }

    private int statsBoxH() {
        return 80;
    }

    private String fitLineToWidth(String raw, int maxWidth) {
        if (this.font.width(raw) <= maxWidth) {
            return raw;
        }
        String ellipsis = "...";
        int avail = Math.max(0, maxWidth - this.font.width(ellipsis));
        return this.font.plainSubstrByWidth(raw, avail) + ellipsis;
    }

    @Override
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;

        guiGraphics.fill(x, y, x + this.imageWidth, y + this.imageHeight, PANEL_BG);
        guiGraphics.renderOutline(x, y, this.imageWidth, this.imageHeight, PANEL_BORDER);
        guiGraphics.renderOutline(x + 1, y + 1, this.imageWidth - 2, this.imageHeight - 2, 0x403CCB7F);

        String status = this.menu.getStatusMessage();
        if (status != null && !status.isBlank()) {
            int statusColor = this.menu.isExportsBlocked() ? TEXT_WARN : TEXT_MUTED;
            String fittedStatus = fitLineToWidth(status, this.imageWidth - 24);
            guiGraphics.drawString(this.font, fittedStatus, x + 12, y + 36, statusColor, false);
        }

        if (this.activeTab == Tab.TRADES && this.tradesPanel != null) {
            this.tradesPanel.render(guiGraphics, this.leftPos + 12, this.topPos + 46, this.imageWidth - 24, 168, mouseX, mouseY);
            this.tradesPanel.renderTooltip(guiGraphics, mouseX, mouseY);
        }

        if (this.activeTab == Tab.MARKET) {
            renderMarketDualGrids(guiGraphics, x, y);
        } else if (this.activeTab == Tab.STATS) {
            renderScrollableStatsBox(guiGraphics);
        }

        // Player inventory + hotbar (hidden on the Villager / Trades tab)
        if (this.activeTab != Tab.TRADES) {
            drawSlotGrid(guiGraphics, x + GeneralMarketMenu.PLAYER_INV_X, y + GeneralMarketMenu.PLAYER_INV_Y, 9, 3);
            drawSlotGrid(guiGraphics, x + GeneralMarketMenu.PLAYER_INV_X, y + GeneralMarketMenu.PLAYER_HOTBAR_Y, 9, 1);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        guiGraphics.drawString(this.font, this.title, this.titleLabelX, this.titleLabelY, 0x404040, false);
        if (this.activeTab != Tab.TRADES) {
            guiGraphics.drawString(this.font, this.playerInventoryTitle, this.inventoryLabelX, this.inventoryLabelY, 0x404040, false);
        }
    }

    private void renderMarketDualGrids(GuiGraphics guiGraphics, int x, int y) {
        // Top inventory: Village Selling (player buys from village)
        guiGraphics.drawString(this.font, "Village Selling (Buy)", x + 12, y + 39, TEXT_ACCENT, false);
        drawSlotGrid(
                guiGraphics,
                x + GeneralMarketMenu.SELLING_GRID_X,
                y + GeneralMarketMenu.SELLING_GRID_Y,
                GeneralMarketMenu.GRID_COLS,
                GeneralMarketMenu.GRID_ROWS
        );
        renderGridScrollbar(
                guiGraphics,
                sellScrollBarX(),
                sellingBoxY(),
                GRID_PIXEL_H,
                this.menu.getSellTotalRows(),
                GeneralMarketMenu.GRID_ROWS,
                Math.max(this.clientSellRowOffset, this.menu.getSellRowOffset())
        );

        // Bottom inventory: Village Buying (village buys from player)
        guiGraphics.drawString(this.font, "Village Buying (Sell)", x + 12, y + 89, TEXT_BUY_TAG, false);
        drawSlotGrid(
                guiGraphics,
                x + GeneralMarketMenu.BUYING_GRID_X,
                y + GeneralMarketMenu.BUYING_GRID_Y,
                GeneralMarketMenu.GRID_COLS,
                GeneralMarketMenu.GRID_ROWS
        );
        renderGridScrollbar(
                guiGraphics,
                buyScrollBarX(),
                buyingBoxY(),
                GRID_PIXEL_H,
                this.menu.getBuyTotalRows(),
                GeneralMarketMenu.GRID_ROWS,
                Math.max(this.clientBuyRowOffset, this.menu.getBuyRowOffset())
        );
    }

    private void renderGridScrollbar(
            GuiGraphics guiGraphics,
            int barX,
            int barY,
            int barH,
            int totalRows,
            int visibleRows,
            int rowOffset
    ) {
        guiGraphics.fill(barX, barY, barX + SCROLL_BAR_W, barY + barH, SCROLL_TRACK);
        guiGraphics.renderOutline(barX, barY, SCROLL_BAR_W, barH, SLOT_BORDER);

        int maxOffset = Math.max(0, totalRows - visibleRows);
        int innerH = Math.max(4, barH - 2);
        if (maxOffset <= 0) {
            guiGraphics.fill(barX + 1, barY + 1, barX + SCROLL_BAR_W - 1, barY + 1 + innerH, 0x553CCB7F);
            return;
        }

        int thumbH = Math.max(8, (int) Math.round(innerH * ((double) visibleRows / totalRows)));
        int thumbRange = Math.max(1, innerH - thumbH);
        int clampedOffset = Mth.clamp(rowOffset, 0, maxOffset);
        int thumbY = barY + 1 + (int) Math.round((clampedOffset / (double) maxOffset) * thumbRange);
        guiGraphics.fill(barX + 1, thumbY, barX + SCROLL_BAR_W - 1, thumbY + thumbH, SCROLL_THUMB);
    }

    private List<String> buildStatsLines() {
        String villageLabel = (this.menu.getVillageName() != null && !this.menu.getVillageName().isBlank())
                ? this.menu.getVillageName()
                : "Village";
        String mood = this.menu.getMoodName();
        String exportStatus = this.menu.isExportsBlocked() ? "BLOCKED (Food Relief)" : "OPEN";
        double bedRatio = this.menu.getVillagerCount() > 0
                ? (double) this.menu.getBedCount() / (double) this.menu.getVillagerCount()
                : 0.0;

        List<String> lines = new ArrayList<>();
        lines.add(villageLabel);
        lines.add(" [" + mood + "]");
        lines.add("Exports: " + exportStatus);
        lines.add("Pop: " + this.menu.getVillagerCount() + " Beds: " + this.menu.getBedCount()
                + String.format(Locale.ROOT, " (%.2f/villager)", bedRatio));
        lines.add("Comfort: " + formatMult(this.menu.getComfortMultiplier()));
        lines.add("Vault: " + GeneralMarketMenu.formatFragments(this.menu.getVillageFragments()));
        lines.add("Demand: Food/Resources/Goods"); 
        lines.add(" " + this.menu.getFoodDemandMult()
                + " / " + formatMult(this.menu.getResourceDemandMult())
                + " / " + formatMult(this.menu.getGoodsDemandMult()));
        lines.add("Biome: Food/Resources/Goods");
        lines.add(" " + this.menu.getBiomeFoodMult()
                + " / " + formatMult(this.menu.getBiomeResourceMult())
                + " / " + formatMult(this.menu.getBiomeGoodsMult()));
        return lines;
    }

    private int maxLineWidth(List<String> lines) {
        int widest = 0;
        for (String line : lines) {
            widest = Math.max(widest, this.font.width(line));
        }
        return widest;
    }

    private int maxVerticalScroll(List<String> lines, boolean hasHorizontalBar) {
        int innerHeight = statsBoxH() - 6 - (hasHorizontalBar ? H_SCROLL_BAR_H + 2 : 0);
        int totalHeight = lines.size() * LINE_HEIGHT;
        return Math.max(0, totalHeight - innerHeight);
    }

    private int maxHorizontalScroll(List<String> lines, int textAreaW) {
        return Math.max(0, maxLineWidth(lines) - textAreaW);
    }

    private void renderScrollableStatsBox(GuiGraphics guiGraphics) {
        int boxX = statsBoxX();
        int boxY = statsBoxY();
        int boxW = statsBoxW();
        int boxH = statsBoxH();

        guiGraphics.fill(boxX, boxY, boxX + boxW, boxY + boxH, SLOT_BG);
        guiGraphics.renderOutline(boxX, boxY, boxW, boxH, SLOT_BORDER);

        List<String> lines = buildStatsLines();
        int baseTextW = boxW - 10;

        boolean hasHBar = maxLineWidth(lines) > baseTextW;
        int maxVScroll = maxVerticalScroll(lines, hasHBar);
        boolean hasVBar = maxVScroll > 0;
        int textAreaW = Math.max(20, baseTextW - (hasVBar ? V_SCROLL_BAR_W + 3 : 0));
        hasHBar = maxLineWidth(lines) > textAreaW;
        maxVScroll = maxVerticalScroll(lines, hasHBar);
        int maxHScroll = maxHorizontalScroll(lines, textAreaW);

        int scrollY = (int) Math.round(Mth.clamp(this.statsVerticalScroll, 0.0, maxVScroll));
        int scrollX = (int) Math.round(Mth.clamp(this.statsHorizontalScroll, 0.0, maxHScroll));

        int textAreaX = boxX + 5;
        int clipTop = boxY + 3;
        int clipBottom = boxY + boxH - 3 - (hasHBar ? H_SCROLL_BAR_H + 2 : 0);

        guiGraphics.enableScissor(textAreaX, clipTop, textAreaX + textAreaW, clipBottom);
        for (int i = 0; i < lines.size(); i++) {
            int lineY = clipTop + i * LINE_HEIGHT - scrollY;
            if (lineY + LINE_HEIGHT < clipTop || lineY > clipBottom) {
                continue;
            }
            int color = switch (i) {
                case 0 -> this.menu.isExportsBlocked() ? TEXT_WARN : TEXT_ACCENT;
                case 1 -> this.menu.isExportsBlocked() ? TEXT_WARN : TEXT_PRIMARY;
                case 2, 3 -> TEXT_PRIMARY;
                default -> TEXT_MUTED;
            };
            guiGraphics.drawString(this.font, lines.get(i), textAreaX - scrollX, lineY, color, false);
        }
        guiGraphics.disableScissor();

        if (hasVBar && maxVScroll > 0) {
            int barX = boxX + boxW - V_SCROLL_BAR_W - 3;
            int barY = clipTop;
            int barH = Math.max(8, clipBottom - clipTop);
            guiGraphics.fill(barX, barY, barX + V_SCROLL_BAR_W, barY + barH, SCROLL_TRACK);

            int thumbH = Math.max(8, (int) Math.round(barH * ((double) barH / (barH + maxVScroll))));
            int thumbRange = Math.max(1, barH - thumbH);
            int thumbY = barY + (int) Math.round((scrollY / (double) maxVScroll) * thumbRange);
            guiGraphics.fill(barX, thumbY, barX + V_SCROLL_BAR_W, thumbY + thumbH, SCROLL_THUMB);
        }

        if (hasHBar && maxHScroll > 0) {
            int hBarX = textAreaX;
            int hBarY = boxY + boxH - H_SCROLL_BAR_H - 2;
            int hBarW = textAreaW;
            guiGraphics.fill(hBarX, hBarY, hBarX + hBarW, hBarY + H_SCROLL_BAR_H, SCROLL_TRACK);

            int thumbW = Math.max(10, (int) Math.round(hBarW * ((double) hBarW / (hBarW + maxHScroll))));
            int thumbRange = Math.max(1, hBarW - thumbW);
            int thumbX = hBarX + (int) Math.round((scrollX / (double) maxHScroll) * thumbRange);
            guiGraphics.fill(thumbX, hBarY, thumbX + thumbW, hBarY + H_SCROLL_BAR_H, SCROLL_THUMB);
        }
    }

    private void sendScrollRow(boolean buyingGrid, int targetRow) {
        int totalRows = buyingGrid ? this.menu.getBuyTotalRows() : this.menu.getSellTotalRows();
        int maxOffset = Math.max(0, totalRows - GeneralMarketMenu.GRID_ROWS);
        int clamped = Mth.clamp(targetRow, 0, maxOffset);

        if (buyingGrid) {
            if (clamped == this.clientBuyRowOffset) return;
            this.clientBuyRowOffset = clamped;
        } else {
            if (clamped == this.clientSellRowOffset) return;
            this.clientSellRowOffset = clamped;
        }

        this.menu.setScrollRowOffset(buyingGrid, clamped);
        PacketDistributor.sendToServer(new MarketScrollPayload(this.menu.getMarketPos(), buyingGrid, clamped));
    }

    private boolean isInsideSellingArea(double mouseX, double mouseY) {
        int x0 = sellingBoxX();
        int y0 = sellingBoxY();
        int x1 = sellScrollBarX() + SCROLL_BAR_W;
        int y1 = y0 + GRID_PIXEL_H;
        return mouseX >= x0 && mouseX <= x1 && mouseY >= y0 && mouseY <= y1;
    }

    private boolean isInsideBuyingArea(double mouseX, double mouseY) {
        int x0 = buyingBoxX();
        int y0 = buyingBoxY();
        int x1 = buyScrollBarX() + SCROLL_BAR_W;
        int y1 = y0 + GRID_PIXEL_H;
        return mouseX >= x0 && mouseX <= x1 && mouseY >= y0 && mouseY <= y1;
    }

    private boolean isInsideSellScrollBar(double mouseX, double mouseY) {
        int bx = sellScrollBarX();
        int by = sellingBoxY();
        return mouseX >= bx - 1 && mouseX <= bx + SCROLL_BAR_W + 1 && mouseY >= by && mouseY <= by + GRID_PIXEL_H;
    }

    private boolean isInsideBuyScrollBar(double mouseX, double mouseY) {
        int bx = buyScrollBarX();
        int by = buyingBoxY();
        return mouseX >= bx - 1 && mouseX <= bx + SCROLL_BAR_W + 1 && mouseY >= by && mouseY <= by + GRID_PIXEL_H;
    }

    private void updateGridScrollFromY(boolean buyingGrid, double mouseY, int barY, int barH, int totalRows) {
        int maxOffset = Math.max(0, totalRows - GeneralMarketMenu.GRID_ROWS);
        if (maxOffset <= 0) return;
        double ratio = Mth.clamp((mouseY - barY) / (double) Math.max(1, barH), 0.0, 1.0);
        int targetRow = (int) Math.round(ratio * maxOffset);
        sendScrollRow(buyingGrid, targetRow);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (this.activeTab == Tab.MARKET && scrollY != 0.0) {
            int delta = scrollY > 0 ? -1 : 1;
            if (isInsideSellingArea(mouseX, mouseY)) {
                int current = Math.max(this.clientSellRowOffset, this.menu.getSellRowOffset());
                sendScrollRow(false, current + delta);
                return true;
            }
            if (isInsideBuyingArea(mouseX, mouseY)) {
                int current = Math.max(this.clientBuyRowOffset, this.menu.getBuyRowOffset());
                sendScrollRow(true, current + delta);
                return true;
            }
        }

        if (this.activeTab == Tab.STATS && isInsideStatsBox(mouseX, mouseY)) {
            List<String> lines = buildStatsLines();
            int baseTextW = statsBoxW() - 10;
            boolean hasHBar = maxLineWidth(lines) > baseTextW;
            int maxVScroll = maxVerticalScroll(lines, hasHBar);
            boolean hasVBar = maxVScroll > 0;
            int textAreaW = Math.max(20, baseTextW - (hasVBar ? V_SCROLL_BAR_W + 3 : 0));
            hasHBar = maxLineWidth(lines) > textAreaW;
            maxVScroll = maxVerticalScroll(lines, hasHBar);
            int maxHScroll = maxHorizontalScroll(lines, textAreaW);

            boolean handled = false;
            if (Screen.hasShiftDown() && maxHScroll > 0) {
                this.statsHorizontalScroll = Mth.clamp(this.statsHorizontalScroll - scrollY * 14.0, 0.0, maxHScroll);
                handled = true;
            } else {
                if (maxVScroll > 0 && scrollY != 0.0) {
                    this.statsVerticalScroll = Mth.clamp(this.statsVerticalScroll - scrollY * 12.0, 0.0, maxVScroll);
                    handled = true;
                }
                if (maxHScroll > 0 && scrollX != 0.0) {
                    this.statsHorizontalScroll = Mth.clamp(this.statsHorizontalScroll - scrollX * 14.0, 0.0, maxHScroll);
                    handled = true;
                }
            }
            if (handled) {
                return true;
            }
        }
        if (this.activeTab == Tab.TRADES && this.tradesPanel != null && this.tradesPanel.mouseScrolled(mouseX, mouseY, scrollY)) {
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && this.activeTab == Tab.MARKET) {
            if (isInsideSellScrollBar(mouseX, mouseY)) {
                this.draggingSellScroll = true;
                updateGridScrollFromY(false, mouseY, sellingBoxY(), GRID_PIXEL_H, this.menu.getSellTotalRows());
                return true;
            }
            if (isInsideBuyScrollBar(mouseX, mouseY)) {
                this.draggingBuyScroll = true;
                updateGridScrollFromY(true, mouseY, buyingBoxY(), GRID_PIXEL_H, this.menu.getBuyTotalRows());
                return true;
            }
        }

        if (this.activeTab == Tab.STATS && button == 0) {
            List<String> lines = buildStatsLines();
            int baseTextW = statsBoxW() - 10;
            boolean hasHBar = maxLineWidth(lines) > baseTextW;
            int maxVScroll = maxVerticalScroll(lines, hasHBar);
            boolean hasVBar = maxVScroll > 0;
            int textAreaW = Math.max(20, baseTextW - (hasVBar ? V_SCROLL_BAR_W + 3 : 0));
            hasHBar = maxLineWidth(lines) > textAreaW;
            maxVScroll = maxVerticalScroll(lines, hasHBar);
            int maxHScroll = maxHorizontalScroll(lines, textAreaW);

            if (maxVScroll > 0 && isInsideVerticalTrack(mouseX, mouseY, hasHBar)) {
                this.draggingVerticalBar = true;
                updateVerticalScrollFromMouseY(mouseY, maxVScroll, hasHBar);
                return true;
            }
            if (maxHScroll > 0 && isInsideHorizontalTrack(mouseX, mouseY, textAreaW)) {
                this.draggingHorizontalBar = true;
                updateHorizontalScrollFromMouseX(mouseX, maxHScroll, textAreaW);
                return true;
            }
        }
        if (this.activeTab == Tab.TRADES && this.tradesPanel != null && this.tradesPanel.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button == 0 && this.activeTab == Tab.MARKET) {
            if (this.draggingSellScroll) {
                updateGridScrollFromY(false, mouseY, sellingBoxY(), GRID_PIXEL_H, this.menu.getSellTotalRows());
                return true;
            }
            if (this.draggingBuyScroll) {
                updateGridScrollFromY(true, mouseY, buyingBoxY(), GRID_PIXEL_H, this.menu.getBuyTotalRows());
                return true;
            }
        }

        if (button == 0 && this.activeTab == Tab.STATS) {
            List<String> lines = buildStatsLines();
            int baseTextW = statsBoxW() - 10;
            boolean hasHBar = maxLineWidth(lines) > baseTextW;
            int maxVScroll = maxVerticalScroll(lines, hasHBar);
            boolean hasVBar = maxVScroll > 0;
            int textAreaW = Math.max(20, baseTextW - (hasVBar ? V_SCROLL_BAR_W + 3 : 0));
            hasHBar = maxLineWidth(lines) > textAreaW;
            maxVScroll = maxVerticalScroll(lines, hasHBar);
            int maxHScroll = maxHorizontalScroll(lines, textAreaW);

            if (this.draggingVerticalBar && maxVScroll > 0) {
                updateVerticalScrollFromMouseY(mouseY, maxVScroll, hasHBar);
                return true;
            }
            if (this.draggingHorizontalBar && maxHScroll > 0) {
                updateHorizontalScrollFromMouseX(mouseX, maxHScroll, textAreaW);
                return true;
            }
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) {
            this.draggingSellScroll = false;
            this.draggingBuyScroll = false;
            this.draggingVerticalBar = false;
            this.draggingHorizontalBar = false;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private boolean isInsideStatsBox(double mouseX, double mouseY) {
        return mouseX >= statsBoxX() && mouseX <= statsBoxX() + statsBoxW()
                && mouseY >= statsBoxY() && mouseY <= statsBoxY() + statsBoxH();
    }

    private boolean isInsideVerticalTrack(double mouseX, double mouseY, boolean hasHBar) {
        int barX = statsBoxX() + statsBoxW() - V_SCROLL_BAR_W - 3;
        int barY = statsBoxY() + 3;
        int barBottom = statsBoxY() + statsBoxH() - 3 - (hasHBar ? H_SCROLL_BAR_H + 2 : 0);
        return mouseX >= barX - 2 && mouseX <= barX + V_SCROLL_BAR_W + 2
                && mouseY >= barY && mouseY <= barBottom;
    }

    private boolean isInsideHorizontalTrack(double mouseX, double mouseY, int textAreaW) {
        int hBarX = statsBoxX() + 5;
        int hBarY = statsBoxY() + statsBoxH() - H_SCROLL_BAR_H - 2;
        return mouseX >= hBarX && mouseX <= hBarX + textAreaW
                && mouseY >= hBarY - 2 && mouseY <= hBarY + H_SCROLL_BAR_H + 2;
    }

    private void updateVerticalScrollFromMouseY(double mouseY, int maxVScroll, boolean hasHBar) {
        int barY = statsBoxY() + 3;
        int barBottom = statsBoxY() + statsBoxH() - 3 - (hasHBar ? H_SCROLL_BAR_H + 2 : 0);
        int barH = Math.max(1, barBottom - barY);
        double ratio = Mth.clamp((mouseY - barY) / (double) barH, 0.0, 1.0);
        this.statsVerticalScroll = ratio * maxVScroll;
    }

    private void updateHorizontalScrollFromMouseX(double mouseX, int maxHScroll, int textAreaW) {
        int hBarX = statsBoxX() + 5;
        double ratio = Mth.clamp((mouseX - hBarX) / (double) Math.max(1, textAreaW), 0.0, 1.0);
        this.statsHorizontalScroll = ratio * maxHScroll;
    }

    private static String formatMult(float value) {
        return String.format(Locale.ROOT, "%.2fx", value);
    }

    private void drawSlotGrid(GuiGraphics guiGraphics, int firstSlotX, int firstSlotY, int cols, int rows) {
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < cols; col++) {
                int sx = firstSlotX + col * 18 - 1;
                int sy = firstSlotY + row * 18 - 1;
                guiGraphics.fill(sx, sy, sx + 18, sy + 18, SLOT_BG);
                guiGraphics.renderOutline(sx, sy, 18, 18, SLOT_BORDER);
            }
        }
    }

    private static String compactPriceLabel(long fragments) {
        if (fragments >= 9L && fragments % 9L == 0L) {
            return (fragments / 9L) + "E";
        }
        return fragments + "f";
    }

    private void renderMarketPriceLabels(GuiGraphics guiGraphics) {
        if (this.activeTab != Tab.MARKET) {
            return;
        }

        // Selling viewport price labels (slots 0..17)
        for (int i = 0; i < GeneralMarketMenu.GRID_SLOT_COUNT; i++) {
            Slot slot = this.menu.slots.get(i);
            if (!slot.isActive() || !slot.hasItem()) {
                continue;
            }
            long price = this.menu.getSellingUnitPrice(i);
            if (price <= 0L) continue;
            drawMiniTag(guiGraphics, slot, compactPriceLabel(price), TEXT_ACCENT);
        }

        // Buying viewport price labels (slots 18..35)
        for (int i = 0; i < GeneralMarketMenu.GRID_SLOT_COUNT; i++) {
            Slot slot = this.menu.slots.get(GeneralMarketMenu.GRID_SLOT_COUNT + i);
            if (!slot.isActive() || !slot.hasItem()) {
                continue;
            }
            long price = this.menu.getBuyingUnitPrice(i);
            if (price < 0L) continue;
            if(price == 0L) {
            	drawMiniTag(guiGraphics, slot, "+" + compactPriceLabel(price), TEXT_WARN);
            } else {
            	drawMiniTag(guiGraphics, slot, "+" + compactPriceLabel(price), TEXT_BUY_TAG);
            }
        }
    }

    private void drawMiniTag(GuiGraphics guiGraphics, Slot slot, String label, int color) {
        float scale = 0.75f;
        int scaledWidth = Math.round(this.font.width(label) * scale);
        int drawX = this.leftPos + slot.x + 16 - scaledWidth;
        int drawY = this.topPos + slot.y - 2;

        guiGraphics.pose().pushPose();
        guiGraphics.pose().translate(drawX, drawY, 300f);
        guiGraphics.pose().scale(scale, scale, 1f);
        guiGraphics.drawString(this.font, label, 0, 0, color, true);
        guiGraphics.pose().popPose();
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics, mouseX, mouseY, partialTick);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        renderMarketPriceLabels(guiGraphics);

        if (this.activeTab!=Tab.TRADES && this.hoveredSlot != null && this.hoveredSlot.isActive() && this.hoveredSlot.index >= 0) {
            int hx = this.leftPos + this.hoveredSlot.x;
            int hy = this.topPos + this.hoveredSlot.y;
            guiGraphics.fill(hx, hy, hx + 16, hy + 16, SLOT_HOVER);
        }

        this.renderTooltip(guiGraphics, mouseX, mouseY);
    }

    @Override
    protected void renderTooltip(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        if (this.hoveredSlot == null || !this.hoveredSlot.isActive() || !this.hoveredSlot.hasItem()) {
            super.renderTooltip(guiGraphics, mouseX, mouseY);
            return;
        }
        
        ItemStack stack = this.hoveredSlot.getItem();
        List<Component> lines = new ArrayList<>(this.getTooltipFromItem(this.minecraft, stack));

        if (this.activeTab == Tab.MARKET && this.hoveredSlot.index < GeneralMarketMenu.GRID_SLOT_COUNT) {
            long buyPrice = this.menu.getSellingUnitPrice(this.hoveredSlot.index);
            lines.add(Component.literal("Buy from Village: " + GeneralMarketMenu.formatFragments(buyPrice) + " / ea")
                    .withStyle(ChatFormatting.GREEN));
            lines.add(Component.literal("Click to Buy (Shift: x8)")
                    .withStyle(ChatFormatting.GRAY));
        } else if (this.activeTab == Tab.MARKET
                && this.hoveredSlot.index >= GeneralMarketMenu.GRID_SLOT_COUNT
                && this.hoveredSlot.index < GeneralMarketMenu.TOTAL_MARKET_SLOTS) {
            int buyingIdx = this.hoveredSlot.index - GeneralMarketMenu.GRID_SLOT_COUNT;
            long sellPrice = this.menu.getBuyingUnitPrice(buyingIdx);
            lines.add(Component.literal("Village Buys For: +" + GeneralMarketMenu.formatFragments(sellPrice) + " / ea")
                    .withStyle(ChatFormatting.AQUA));
            lines.add(Component.literal("Click to Sell from Inventory (Shift: x8)")
                    .withStyle(ChatFormatting.GRAY));
        } else if (this.hoveredSlot.index >= GeneralMarketMenu.TOTAL_MARKET_SLOTS) {
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            long unitSell = this.menu.getSellQuote(itemId);
            if (unitSell > 0L) {
                lines.add(Component.literal("Sell to Village: +" + GeneralMarketMenu.formatFragments(unitSell) + " / ea")
                        .withStyle(ChatFormatting.AQUA));
                lines.add(Component.literal("Click to Sell (Shift: x8)")
                        .withStyle(ChatFormatting.GRAY));
            } else if (!stack.is(Items.EMERALD) && !stack.is(Items.EMERALD_BLOCK)) {
                requestQuoteRefresh();
            }
        }
        //ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem().asItem());
        long stock = this.menu.getSellingDbStock(this.hoveredSlot.index);//this.menu.getSellingStock(itemId);
        lines.add(Component.literal("Village Stock: " + String.format(Locale.ROOT, "%,d", stock))
                .withStyle(ChatFormatting.YELLOW));

        guiGraphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if ((this.activeTab == Tab.TRADES || this.activeTab == Tab.STATS) && ++this.tradesRefreshTicks >= 20) {
            this.tradesRefreshTicks = 0;
            PacketDistributor.sendToServer(new GeneralMarketActionPayload(
                    menu.getMarketPos(),
                    GeneralMarketActionPayload.ActionType.REFRESH_SYNC,
                    activeTab.index
            ));
        }
    }

    private void requestQuoteRefresh() {
        long now = Util.getMillis();
        if (now - lastQuoteRequestMs < 1000L) return;
        lastQuoteRequestMs = now;
        PacketDistributor.sendToServer(new GeneralMarketActionPayload(
                menu.getMarketPos(),
                GeneralMarketActionPayload.ActionType.REFRESH_SYNC,
                0
        ));
    }
    
    private boolean isPlayerSlotHidden(Slot slot) {
        return this.activeTab == Tab.TRADES && slot.container == this.playerInventory;
    }

    @Override
    protected void renderSlot(GuiGraphics guiGraphics, Slot slot) {
        if (isPlayerSlotHidden(slot)) {
            return;
        }
        super.renderSlot(guiGraphics, slot);
    }

    @Override
    protected boolean isHovering(int x, int y, int width, int height, double mouseX, double mouseY) {
        if (this.activeTab == Tab.TRADES && y >= GeneralMarketMenu.PLAYER_INV_Y) {
            return false;
        }
        return super.isHovering(x, y, width, height, mouseX, mouseY);
    }

    @Override
    protected void slotClicked(Slot slot, int slotId, int mouseButton, net.minecraft.world.inventory.ClickType type) {
        if (slot != null && isPlayerSlotHidden(slot)) {
            return;
        }
        super.slotClicked(slot, slotId, mouseButton, type);
    }
    
    private static String compactCountLabel(long count) {
        if (count < 1_000L) return String.valueOf(count);
        if (count < 10_000L) return String.format(Locale.ROOT, "%.1fk", count / 1_000.0);
        if (count < 1_000_000L) return (count / 1_000L) + "k";
        return String.format(Locale.ROOT, "%.1fM", count / 1_000_000.0);
    }
}