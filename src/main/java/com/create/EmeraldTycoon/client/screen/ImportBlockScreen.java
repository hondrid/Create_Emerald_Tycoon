package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.menu.ImportBlockMenu;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

public class ImportBlockScreen extends AbstractContainerScreen<ImportBlockMenu> {

    public ImportBlockScreen(ImportBlockMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 176;
        this.imageHeight = 166;
    }

    @Override
    protected void renderBg(GuiGraphics g, float partialTick, int mouseX, int mouseY) {
        g.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xEE121417);
        g.renderOutline(leftPos, topPos, imageWidth, imageHeight, 0xFF2E8B57);
        for (Slot slot : menu.slots) {
            g.fill(leftPos + slot.x - 1, topPos + slot.y - 1, leftPos + slot.x + 17, topPos + slot.y + 17, 0xFF3A424D);
            g.fill(leftPos + slot.x, topPos + slot.y, leftPos + slot.x + 16, topPos + slot.y + 16, 0xFF1B1F24);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, title, 8, 6, 0x5CE69A, false);
        g.drawString(font, "Collected: " + GeneralMarketMenu.formatFragments(menu.getCoinFragments()), 8, 18, 0xF0F4F8, false);
        g.drawString(font, menu.isLinked() ? "Selling to the linked market" : "Paused: no market in range",
                8, 58, menu.isLinked() ? 0x9AA5B1 : 0xF59E0B, false);
        g.drawString(font, playerInventoryTitle, 8, 72, 0x9AA5B1, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        renderTooltip(g, mouseX, mouseY);
    }
}
