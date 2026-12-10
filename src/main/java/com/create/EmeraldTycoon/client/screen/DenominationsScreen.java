package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.economy.EmeraldDenomination;
import com.create.EmeraldTycoon.menu.DenominationsMenu;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.network.DenominationTransactionPayload;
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
    private static final int SLOT_BG = 0xFF1B1F24;
    private static final int SLOT_BORDER = 0xFF3A424D;
    private static final int TEXT_PRIMARY = 0xF0F4F8;
    private static final int TEXT_ACCENT = 0x5CE69A;
    private static final int TEXT_MUTED = 0x9AA5B1;
    private static final int TEXT_WARN = 0xF59E0B;

    private static final int[] BATCH_COUNTS = {1, 8, 64};
    private int batchIndex = 0;
    private Button batchButton;
    private String lastActionNote = "";

    public DenominationsScreen(DenominationsMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        this.imageWidth = 186;
        this.imageHeight = 216;
        this.titleLabelX = 12;
        this.titleLabelY = 8;
        this.inventoryLabelX = 12;
        this.inventoryLabelY = 120;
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

        // One row per EmeraldDenomination value: Deposit (-) and Withdraw (+)
        EmeraldDenomination[] denoms = EmeraldDenomination.values();
        int rowStartY = y + 48;
        int rowStepY = 23;

        for (int i = 0; i < denoms.length; i++) {
            final EmeraldDenomination denom = denoms[i];
            int rowY = rowStartY + i * rowStepY;

            // Deposit from player inventory -> vault/village
            this.addRenderableWidget(
                    Button.builder(Component.literal("Dep"), btn -> sendTransaction(denom, true))
                            .bounds(x + this.imageWidth - 78, rowY + 1, 30, 14)
                            .build()
            );

            // Withdraw from vault/village -> player inventory
            this.addRenderableWidget(
                    Button.builder(Component.literal("Wdr"), btn -> sendTransaction(denom, false))
                            .bounds(x + this.imageWidth - 44, rowY + 1, 32, 14)
                            .build()
            );
        }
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
                + count + "x " + shortDenomName(denom);
    }

    private static String shortDenomName(EmeraldDenomination denom) {
        String name = denom.name().replace('_', ' ').toLowerCase(Locale.ROOT);
        if (name.length() > 14) {
            return name.substring(0, 14);
        }
        return name;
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
        int rowStartY = y + 48;
        int rowStepY = 23;

        for (int i = 0; i < denoms.length; i++) {
            EmeraldDenomination denom = denoms[i];
            int rowY = rowStartY + i * rowStepY;
            int rowH = 16;

            guiGraphics.fill(cardX, rowY, cardX + cardW - 72, rowY + rowH, CARD_BG);
            guiGraphics.renderOutline(cardX, rowY, cardW - 72, rowH, CARD_BORDER);

            String label = shortDenomName(denom) + " (" + denom.getFragmentsPerUnit() + "f)";
            guiGraphics.drawString(this.font, label, cardX + 5, rowY + 4, TEXT_PRIMARY, false);
        }
    }


    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(guiGraphics, mouseX, mouseY, partialTick);
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        this.renderTooltip(guiGraphics, mouseX, mouseY);
    }
}