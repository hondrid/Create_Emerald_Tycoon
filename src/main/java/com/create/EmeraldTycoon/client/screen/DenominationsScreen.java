package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.EmeraldDenomination;
import com.create.EmeraldTycoon.menu.DenominationsMenu;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.network.DenominationTransactionPayload;
import com.create.EmeraldTycoon.network.GeneralMarketActionPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Locale;

public class DenominationsScreen extends AbstractContainerScreen<DenominationsMenu> {

    private static final int PANEL_BG = 0xEE121417;
    private static final int PANEL_BORDER = 0xFF2E8B57;
    private static final int CARD_BG = 0xFF1B1F24;
    private static final int CARD_BORDER = 0xFF3A424D;
    private static final int TEXT_PRIMARY = 0xF0F4F8;
    private static final int TEXT_ACCENT = 0x5CE69A;
    private static final int TEXT_MUTED = 0x9AA5B1;
    private static final int TEXT_WARN = 0xF59E0B;

    private static final int ROW_START_Y = 48;
    private static final int ROW_HEIGHT = 32;
    private static final int ROW_STEP_Y = 28;
    private static final int FOOTER_HEIGHT = 24;

    private static final int[] BATCH_COUNTS = {1, 8, 64};
    private int batchIndex = 0;
    private Button batchButton;
    private String lastActionNote = "";

    public DenominationsScreen(DenominationsMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = 186;
        this.imageHeight = ROW_START_Y + EmeraldDenomination.values().length * ROW_STEP_Y + FOOTER_HEIGHT;
        this.titleLabelX = 12;
        this.titleLabelY = 8;
    }

    private int currentBatchCount() {
        return BATCH_COUNTS[batchIndex % BATCH_COUNTS.length];
    }

    @Override
    protected void init() {
        super.init();

        int x = this.leftPos;
        int y = this.topPos;

        // Top-right batch size cycle button (x1 / x8 / x64)
        this.batchButton = this.addRenderableWidget(
                Button.builder(Component.literal("x" + currentBatchCount()), btn -> {
                    batchIndex = (batchIndex + 1) % BATCH_COUNTS.length;
                    btn.setMessage(Component.literal("x" + currentBatchCount()));
                })
                        .bounds(x + this.imageWidth - 44, y + 6, 32, 14)
                        .build()
        );

        // One card per EmeraldDenomination: 2-line label on left, stacked Deposit & Withdraw buttons on right
        EmeraldDenomination[] denoms = EmeraldDenomination.values();
        int btnX = x + this.imageWidth - 70;
        int btnW = 58;
        int btnH = 14;

        for (int i = 0; i < denoms.length; i++) {
            final EmeraldDenomination denom = denoms[i];
            int rowY = y + ROW_START_Y + i * ROW_STEP_Y;

            // Line 1: Deposit from player inventory -> vault/village
            this.addRenderableWidget(
                    Button.builder(Component.literal("Deposit"), btn -> sendTransaction(denom, true))
                            .bounds(btnX, rowY, btnW, btnH)
                            .build()
            );

            // Line 2: Withdraw from vault/village -> player inventory
            this.addRenderableWidget(
                    Button.builder(Component.literal("Withdraw"), btn -> sendTransaction(denom, false))
                            .bounds(btnX, rowY + 14, btnW, btnH)
                            .build()
            );
        }

        // Bottom Back button
        int backY = y + this.imageHeight - 20;
        this.addRenderableWidget(
                Button.builder(Component.literal("Back"), btn -> onBackPressed())
                        .bounds(x + 12, backY, this.imageWidth - 24, 14)
                        .build()
        );
    }

    private void onBackPressed() {
        if (this.minecraft != null && this.minecraft.player != null) {
            PacketDistributor.sendToServer(new GeneralMarketActionPayload(
                    this.menu.getBlockPos(),
                    GeneralMarketActionPayload.ActionType.SELECT_TAB,
                    GeneralMarketMenu.TAB_MARKET
            ));
        }
        this.onClose();
    }

    private void sendTransaction(EmeraldDenomination denom, boolean deposit) {
        if (this.minecraft == null || this.minecraft.player == null) {
            return;
        }
        int count = currentBatchCount();
        PacketDistributor.sendToServer(new DenominationTransactionPayload(
                this.menu.getBlockPos(),
                denom.ordinal(),
                count,
                deposit
        ));
        this.lastActionNote = (deposit ? "Deposited " : "Withdrew ")
                + count + "x " + formatDenomName(denom);
    }

    private static String formatDenomName(EmeraldDenomination denom) {
        String[] parts = denom.name().toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (!sb.isEmpty()) sb.append(' ');
            sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return sb.toString();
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

        // Outer dark panel + emerald border
        guiGraphics.fill(x, y, x + this.imageWidth, y + this.imageHeight, PANEL_BG);
        guiGraphics.renderOutline(x, y, this.imageWidth, this.imageHeight, PANEL_BORDER);
        guiGraphics.renderOutline(x + 1, y + 1, this.imageWidth - 2, this.imageHeight - 2, 0x403CCB7F);

        // Balance summary card
        int cardX = x + 12;
        int cardY = y + 22;
        int cardW = this.imageWidth - 24;
        int cardH = 22;
        guiGraphics.fill(cardX, cardY, cardX + cardW, cardY + cardH, CARD_BG);
        guiGraphics.renderOutline(cardX, cardY, cardW, cardH, CARD_BORDER);

        long fragments = this.menu.getSyncedFragments();
        String linkTag = this.menu.isLinkedToVillage() ? " [VILLAGE]" : " [LOCAL]";
        guiGraphics.drawString(
                this.font,
                "Balance: " + GeneralMarketMenu.formatFragments(fragments) + linkTag,
                cardX + 5,
                cardY + 4,
                TEXT_ACCENT,
                false
        );

        String subLine = !this.lastActionNote.isBlank()
                ? this.lastActionNote
                : "1E = 9f  |  1 Block = 81f  |  Batch: x" + currentBatchCount();
        guiGraphics.drawString(
                this.font,
                subLine,
                cardX + 5,
                cardY + 13,
                this.menu.isLinkedToVillage() ? TEXT_MUTED : TEXT_WARN,
                false
        );

        // Denomination rows
        EmeraldDenomination[] denoms = EmeraldDenomination.values();
        int labelBoxW = cardW - 62;

        for (int i = 0; i < denoms.length; i++) {
            EmeraldDenomination denom = denoms[i];
            int rowY = y + ROW_START_Y + i * ROW_STEP_Y;

            guiGraphics.fill(cardX, rowY, cardX + labelBoxW, rowY + ROW_HEIGHT, CARD_BG);
            guiGraphics.renderOutline(cardX, rowY, labelBoxW, ROW_HEIGHT, CARD_BORDER);

            // Line 1: Denomination Name
            String nameLine = fitLineToWidth(formatDenomName(denom), labelBoxW - 10);
            guiGraphics.drawString(this.font, nameLine, cardX + 5, rowY + 4, TEXT_PRIMARY, false);

            // Line 2: Fragment amount per unit
            String fragLine = denom.getFragmentsPerUnit() + " fragments";
            guiGraphics.drawString(this.font, fragLine, cardX + 5, rowY + 16, TEXT_ACCENT, false);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics guiGraphics, int mouseX, int mouseY) {
        // Render only the screen title; omit the "Inventory" label
        guiGraphics.drawString(this.font, this.title, this.titleLabelX, this.titleLabelY, 0x404040, false);
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics, mouseX, mouseY, partialTick);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        this.renderTooltip(guiGraphics, mouseX, mouseY);
    }
    
    
}