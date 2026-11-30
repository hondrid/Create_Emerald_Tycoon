package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.menu.DenominationsMenu;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.network.OpenDenominationsPayload;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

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
    private static final int TEXT_PRIMARY = 0xF0F4F8;
    private static final int TEXT_ACCENT = 0x5CE69A;
    private static final int TEXT_MUTED = 0x9AA5B1;

    private final Inventory playerInventory;
    private Tab activeTab = Tab.TRADE;
    private Button tradeTabButton;
    private Button statsTabButton;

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

        int tabY = this.topPos + 22;
        this.tradeTabButton = this.addRenderableWidget(
                Button.builder(Component.literal("Trade"), btn -> setTab(Tab.TRADE))
                        .bounds(this.leftPos + 12, tabY, 54, 16)
                        .build()
        );

        this.statsTabButton = this.addRenderableWidget(
                Button.builder(Component.literal("Stats"), btn -> setTab(Tab.STATS))
                        .bounds(this.leftPos + 70, tabY, 54, 16)
                        .build()
        );

        applyTabState();

        this.addRenderableWidget(
                Button.builder(Component.literal("Denoms"), btn -> {
                    if (this.minecraft != null && this.minecraft.player != null) {
                        PacketDistributor.sendToServer(new OpenDenominationsPayload(this.menu.getMarketPos()));
                    }
                })
                .bounds(this.leftPos + this.imageWidth - 62, tabY, 50, 16)
                .build()
        );
    }

    private void setTab(Tab newTab) {
        this.activeTab = newTab;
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

    @Override
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;

        guiGraphics.fill(x, y, x + this.imageWidth, y + this.imageHeight, PANEL_BG);
        guiGraphics.renderOutline(x, y, this.imageWidth, this.imageHeight, PANEL_BORDER);
        guiGraphics.renderOutline(x + 1, y + 1, this.imageWidth - 2, this.imageHeight - 2, 0x403CCB7F);

        if (this.activeTab == Tab.TRADE) {
            drawSlotGrid(
                    guiGraphics,
                    x + GeneralMarketMenu.MARKET_GRID_X,
                    y + GeneralMarketMenu.MARKET_GRID_Y,
                    GeneralMarketMenu.MARKET_COLS,
                    GeneralMarketMenu.MARKET_ROWS
            );

            for (int i = 0; i < GeneralMarketMenu.MARKET_SLOT_COUNT; i++) {
                Slot slot = this.menu.slots.get(i);
                if (slot.hasItem()) {
                    long buyPrice = this.menu.getBuyPriceForSlot(i);
                    String label = compactPriceLabel(buyPrice);
                    int tagX = x + slot.x + 16 - this.font.width(label);
                    int tagY = y + slot.y - 1;
                    guiGraphics.pose().pushPose();
                    guiGraphics.pose().translate(0, 0, 220f);
                    guiGraphics.drawString(this.font, label, tagX, tagY, TEXT_ACCENT, true);
                    guiGraphics.pose().popPose();
                }
            }
        } else {
            int boxX = x + 12;
            int boxY = y + 44;
            int boxW = this.imageWidth - 24;
            int boxH = 44;
            guiGraphics.fill(boxX, boxY, boxX + boxW, boxY + boxH, SLOT_BG);
            guiGraphics.renderOutline(boxX, boxY, boxW, boxH, SLOT_BORDER);

            guiGraphics.drawString(
                    this.font,
                    this.menu.getVillageName() + " [" + this.menu.getMoodName() + "]",
                    boxX + 6,
                    boxY + 5,
                    TEXT_ACCENT,
                    false
            );
            guiGraphics.drawString(
                    this.font,
                    "Villagers: " + this.menu.getVillagerCount() + "   Beds: " + this.menu.getBedCount(),
                    boxX + 6,
                    boxY + 17,
                    TEXT_PRIMARY,
                    false
            );
            guiGraphics.drawString(
                    this.font,
                    "Treasury: " + GeneralMarketMenu.formatFragments(this.menu.getVillageFragments()),
                    boxX + 6,
                    boxY + 29,
                    TEXT_MUTED,
                    false
            );
        }

        drawSlotGrid(guiGraphics, x + GeneralMarketMenu.PLAYER_INV_X, y + GeneralMarketMenu.PLAYER_INV_Y, 9, 3);
        drawSlotGrid(guiGraphics, x + GeneralMarketMenu.PLAYER_INV_X, y + GeneralMarketMenu.PLAYER_HOTBAR_Y, 9, 1);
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
            if (!slot.hasItem()) {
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
            long unitBuy = GeneralMarketMenu.computeUnitBuyPrice(null, stack.getItem(), null);
            long unitSell = GeneralMarketMenu.computeUnitSellPrice(unitBuy);
            lines.add(Component.literal("Sell Value: +" + GeneralMarketMenu.formatFragments(unitSell) + " / ea")
                    .withStyle(ChatFormatting.AQUA));
            lines.add(Component.literal("Click to Sell to Market")
                    .withStyle(ChatFormatting.GRAY));
        }

        guiGraphics.renderComponentTooltip(this.font, lines, mouseX, mouseY);
    }
}