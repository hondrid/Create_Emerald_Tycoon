package com.create.EmeraldTycoon.client.screen;

import javax.annotation.Nullable;

import com.create.EmeraldTycoon.economy.CurrencyMath;
import com.create.EmeraldTycoon.economy.EmeraldDenomination;
import com.create.EmeraldTycoon.menu.DenominationsMenu;
import com.create.EmeraldTycoon.network.DenominationTransactionPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

public class DenominationsScreen extends AbstractContainerScreen<DenominationsMenu> {
    private static final int[] STEP_OPTIONS = {1, 10, 64};
    private int stepIndex = 0;
    private Button stepButton;
    
    @Nullable
    private final Screen parentScreen;

    public DenominationsScreen(DenominationsMenu menu, Inventory playerInventory, Component title) {
        this(menu, playerInventory, title, null);
        this.imageWidth = 220;
        this.imageHeight = 216;
        this.inventoryLabelY = 121;
    }

    public DenominationsScreen(
            DenominationsMenu menu,
            Inventory playerInventory,
            Component title,
            @Nullable Screen parentScreen
    ) {
        super(menu, playerInventory, title);
        this.parentScreen = parentScreen;
    }
    
    @Override
    protected void init() {
        super.init();

        int left = this.leftPos;
        int top = this.topPos;

        
        int btnWidth = 48;
        int btnHeight = 18;
        int btnX = this.leftPos + this.imageWidth - btnWidth - 8;
        int btnY = this.topPos + 6;
        
        stepButton = this.addRenderableWidget(
                Button.builder(Component.literal("Step: " + STEP_OPTIONS[stepIndex] + "x"), btn -> {
                    stepIndex = (stepIndex + 1) % STEP_OPTIONS.length;
                    stepButton.setMessage(Component.literal("Step: " + STEP_OPTIONS[stepIndex] + "x"));
                }).bounds(left + this.imageWidth - 68, top + 6, 60, 16).build()
        );

        EmeraldDenomination[] denoms = EmeraldDenomination.values();
        int rowStartY = top + 28;
        int rowHeight = 15;

        for (int i = 0; i < denoms.length; i++) {
            EmeraldDenomination denom = denoms[i];
            int y = rowStartY + i * rowHeight;

            this.addRenderableWidget(
                    Button.builder(Component.literal("+"), btn -> sendTransaction(denom, true))
                            .bounds(left + this.imageWidth - 52, y, 20, 13)
                            .build()
            );

            this.addRenderableWidget(
                    Button.builder(Component.literal("-"), btn -> sendTransaction(denom, false))
                            .bounds(left + this.imageWidth - 28, y, 20, 13)
                            .build()
            );
        }
        
        this.addRenderableWidget(
                Button.builder(Component.literal("Back"), btn -> {
                    if (this.minecraft != null) {
                        if (this.parentScreen != null) {
                            this.minecraft.setScreen(this.parentScreen);
                        } else {
                            this.onClose();
                        }
                    }
                })
                .bounds(btnX, btnY, btnWidth, btnHeight)
                .build()
        );
    }

    private void sendTransaction(EmeraldDenomination denom, boolean deposit) {
        int count = STEP_OPTIONS[stepIndex];
        PacketDistributor.sendToServer(new DenominationTransactionPayload(
                this.menu.getBlockPos(),
                denom.ordinal(),
                count,
                deposit
        ));
    }

    @Override
    protected void renderBg(GuiGraphics guiGraphics, float partialTick, int mouseX, int mouseY) {
        guiGraphics.fill(this.leftPos, this.topPos, this.leftPos + this.imageWidth, this.topPos + this.imageHeight, 0xCC181A20);
        guiGraphics.renderOutline(this.leftPos, this.topPos, this.imageWidth, this.imageHeight, 0xFF55AA55);
    }

    @Override
    protected void renderLabels(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        guiGraphics.drawString(this.font, this.title, 8, 8, 0xFFFFFF, false);

        long fragments = this.menu.getSyncedFragments();
        String formatted = CurrencyMath.formatEmeralds(fragments);
        String sourceLabel = this.menu.isLinkedToVillage() ? "[Village Bank]" : "[Local Buffer]";
        guiGraphics.drawString(
                this.font,
                formatted + " (" + fragments + " fr) " + sourceLabel,
                8,
                19,
                0x88FF88,
                false
        );

        EmeraldDenomination[] denoms = EmeraldDenomination.values();
        int rowStartY = 30;
        int rowHeight = 15;
        for (int i = 0; i < denoms.length; i++) {
            EmeraldDenomination denom = denoms[i];
            String label = denom.displayName() + " (" + denom.fragmentsPerUnit() + "f)";
            guiGraphics.drawString(this.font, label, 8, rowStartY + i * rowHeight, 0xE0E0E0, false);
        }

        guiGraphics.drawString(this.font, this.playerInventoryTitle, 8, this.inventoryLabelY, 0xCCCCCC, false);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics, mouseX, mouseY, partialTick);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        this.renderTooltip(guiGraphics, mouseX, mouseY);
    }
}