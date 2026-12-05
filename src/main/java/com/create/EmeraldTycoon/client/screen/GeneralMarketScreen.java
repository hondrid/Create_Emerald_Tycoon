package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.network.GeneralMarketActionPayload;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class GeneralMarketScreen extends AbstractContainerScreen<GeneralMarketMenu> {

    private enum Tab {
        TRADE,
        STATS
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
    private static final int TEXT_MUTED = 0x9AA5B1;
    private static final int TEXT_WARN = 0xF59E0B;

    private static final int LINE_HEIGHT = 10;
    private static final int V_SCROLL_BAR_W = 5;
    private static final int H_SCROLL_BAR_H = 4;

    private final Inventory playerInventory;
    private Tab activeTab = Tab.TRADE;
    private Button tradeTabButton;
    private Button statsTabButton;

    private double statsVerticalScroll = 0.0;
    private double statsHorizontalScroll = 0.0;
    private boolean draggingVerticalBar = false;
    private boolean draggingHorizontalBar = false;
    
    private long lastQuoteRequestMs = 0L;

    public GeneralMarketScreen(GeneralMarketMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);

        this.playerInventory = playerInventory;
        this.imageWidth = 186;
        this.imageHeight = 192;
        this.titleLabelX = 12;
        this.titleLabelY = 8;
        this.inventoryLabelX = 12;
        this.inventoryLabelY = 94;
    }

    @Override
    protected void init() {
        super.init();

        int tabY = this.topPos + 20;
        this.tradeTabButton = this.addRenderableWidget(
                Button.builder(Component.literal("Trade"), btn -> setTab(Tab.TRADE))
                        .bounds(this.leftPos + 12, tabY, 50, 14)
                        .build()
        );

        this.statsTabButton = this.addRenderableWidget(
                Button.builder(Component.literal("Stats"), btn -> setTab(Tab.STATS))
                        .bounds(this.leftPos + 66, tabY, 50, 14)
                        .build()
        );

        applyTabState();

        this.addRenderableWidget(
                Button.builder(Component.literal("Denoms"), btn -> {
                    if (this.minecraft != null && this.minecraft.player != null) {
                        PacketDistributor.sendToServer(new OpenDenominationsPayload(this.menu.getMarketPos()));
                    }
                })
                        .bounds(this.leftPos + this.imageWidth - 62, tabY, 50, 14)
                        .build()
        );
    }

    private void setTab(Tab newTab) {
        this.activeTab = newTab;
        if (newTab == Tab.STATS) {
            this.statsVerticalScroll = 0.0;
            this.statsHorizontalScroll = 0.0;
        }
        applyTabState();
    }

    private void applyTabState() {
        boolean isTrade = (this.activeTab == Tab.TRADE);
        this.menu.setMarketSlotsActive(isTrade);
        if (this.tradeTabButton != null) {
            this.tradeTabButton.active = !isTrade;
        }
        if (this.statsTabButton != null) {
            this.statsTabButton.active = isTrade;
        }
    }

    private int statsBoxX() {
        return this.leftPos + 12;
    }

    private int statsBoxY() {
        return this.topPos + 45;
    }

    private int statsBoxW() {
        return this.imageWidth - 24;
    }

    private int statsBoxH() {
        return 46;
    }

    private List<String> buildStatsLines() {
        String villageLabel = (this.menu.getVillageName() != null && !this.menu.getVillageName().isBlank())
                ? this.menu.getVillageName()
                : "Village";
        String mood = this.menu.getMoodName();
        String exportStatus = this.menu.isExportsBlocked() ? "BLOCKED (Food Relief Open)" : "OPEN";
        double bedRatio = this.menu.getVillagerCount() > 0
                ? (double) this.menu.getBedCount() / (double) this.menu.getVillagerCount()
                : 0.0;

        List<String> lines = new ArrayList<>();
        lines.add(villageLabel + "  [" + mood + "]");
        lines.add("Exports: " + exportStatus);
        lines.add("Pop: " + this.menu.getVillagerCount() + "  Beds: " + this.menu.getBedCount()
                + String.format(Locale.ROOT, " (%.2f/v)", bedRatio));
        lines.add("Comfort: " + formatMult(this.menu.getComfortMultiplier())
                + "  Vault: " + GeneralMarketMenu.formatFragments(this.menu.getVillageFragments()));
        lines.add("Demand F/R/G: " + formatMult(this.menu.getFoodDemandMult())
                + " / " + formatMult(this.menu.getResourceDemandMult())
                + " / " + formatMult(this.menu.getGoodsDemandMult()));
        lines.add("Biome F/R/G: " + formatMult(this.menu.getBiomeFoodMult())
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

        if (this.activeTab == Tab.TRADE) {
            drawSlotGrid(
                    guiGraphics,
                    x + GeneralMarketMenu.MARKET_GRID_X,
                    y + GeneralMarketMenu.MARKET_GRID_Y,
                    GeneralMarketMenu.MARKET_COLS,
                    GeneralMarketMenu.MARKET_ROWS
            );
        } else {
            renderScrollableStatsBox(guiGraphics);
        }

        drawSlotGrid(guiGraphics, x + GeneralMarketMenu.PLAYER_INV_X, y + GeneralMarketMenu.PLAYER_INV_Y, 9, 3);
        drawSlotGrid(guiGraphics, x + GeneralMarketMenu.PLAYER_INV_X, y + GeneralMarketMenu.PLAYER_HOTBAR_Y, 9, 1);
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

        // Determine bars iteratively so both axes account for each other cleanly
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

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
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
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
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
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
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
        if (this.activeTab != Tab.TRADE) {
            return;
        }

        for (int i = 0; i < GeneralMarketMenu.MARKET_SLOT_COUNT; i++) {
            Slot slot = this.menu.slots.get(i);
            if (!slot.isActive() || !slot.hasItem()) {
                continue;
            }
            String label = compactPriceLabel(this.menu.getBuyPriceForSlot(i));
            float scale = 0.75f;
            int scaledWidth = Math.round(this.font.width(label) * scale);
            int drawX = this.leftPos + slot.x + 16 - scaledWidth;
            int drawY = this.topPos + slot.y - 2;

            guiGraphics.pose().pushPose();
            guiGraphics.pose().translate(drawX, drawY, 300f);
            guiGraphics.pose().scale(scale, scale, 1f);
            guiGraphics.drawString(this.font, label, 0, 0, TEXT_ACCENT, true);
            guiGraphics.pose().popPose();
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics, mouseX, mouseY, partialTick);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        renderMarketPriceLabels(guiGraphics);

        if (this.hoveredSlot != null && this.hoveredSlot.isActive() && this.hoveredSlot.index >= 0) {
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

        if (this.hoveredSlot.index < GeneralMarketMenu.MARKET_SLOT_COUNT && this.activeTab == Tab.TRADE) {
            long buyPrice = this.menu.getBuyPriceForSlot(this.hoveredSlot.index);
            lines.add(Component.literal("Buy Price: " + GeneralMarketMenu.formatFragments(buyPrice) + " / ea")
                    .withStyle(ChatFormatting.GREEN));
            lines.add(Component.literal("Click to Buy (Shift: x8)")
                    .withStyle(ChatFormatting.GRAY));
        } else if (this.hoveredSlot.index >= GeneralMarketMenu.MARKET_SLOT_COUNT) {
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            long unitSell = this.menu.getSellQuote(itemId);
            if (unitSell > 0L) {
                lines.add(Component.literal("Sell Value: +" + GeneralMarketMenu.formatFragments(unitSell) + " / ea")
                        .withStyle(ChatFormatting.AQUA));
                lines.add(Component.literal("Click to Sell to Market").withStyle(ChatFormatting.GRAY));
            } else if (!stack.is(Items.EMERALD) && !stack.is(Items.EMERALD_BLOCK)) {
                requestQuoteRefresh();
            }
        }

        guiGraphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
    }
    

	private void requestQuoteRefresh() {
	    long now = Util.getMillis();
	    if (now - lastQuoteRequestMs < 1000L) return;
	    lastQuoteRequestMs = now;
	    PacketDistributor.sendToServer(new GeneralMarketActionPayload(
	            this.menu.getMarketPos(), GeneralMarketActionPayload.ActionType.REFRESH_SYNC, 0, 0, null, 0L));
	}
}