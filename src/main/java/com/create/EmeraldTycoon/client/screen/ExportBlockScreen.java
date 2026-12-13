package com.create.EmeraldTycoon.client.screen;

import com.create.EmeraldTycoon.block.entity.ExportBlockEntity;
import com.create.EmeraldTycoon.menu.ExportBlockMenu;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import com.create.EmeraldTycoon.network.ExportAmountPayload;
import com.create.EmeraldTycoon.network.OpenDenominationsPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

public class ExportBlockScreen extends AbstractContainerScreen<ExportBlockMenu> {
    private static final int FILTERS = ExportBlockEntity.FILTER_SLOTS;

    private final EditBox[] boxes = new EditBox[FILTERS];
    private final Button[] ups = new Button[FILTERS];
    private final Button[] downs = new Button[FILTERS];
    private Button bankButton;

    public ExportBlockScreen(ExportBlockMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 176;
        this.imageHeight = 200;
    }

    @Override
    protected void init() {
        super.init();
        bankButton = addRenderableWidget(Button.builder(Component.literal("Bank"),
                        b -> PacketDistributor.sendToServer(new OpenDenominationsPayload(menu.getBlockPos())))
                .bounds(leftPos + imageWidth - 40, topPos + 15, 34, 14).build());

        for (int i = 0; i < FILTERS; i++) {
            final int slot = i;
            Slot s = menu.slots.get(i);
            EditBox box = new EditBox(font, leftPos + s.x + 19, topPos + s.y + 1, 20, 14, Component.literal("Amount"));
            box.setMaxLength(2);
            box.setFilter(text -> text.matches("\\d*"));
            box.setValue(String.valueOf(menu.getAmount(i)));
            box.setResponder(text -> {
                if (!text.isEmpty()) send(slot, Integer.parseInt(text));
            });
            boxes[i] = addRenderableWidget(box);
            ups[i] = addRenderableWidget(Button.builder(Component.literal("\u25B2"), b -> step(slot, 1))
                    .bounds(leftPos + s.x + 40, topPos + s.y - 1, 10, 9).build());
            downs[i] = addRenderableWidget(Button.builder(Component.literal("\u25BC"), b -> step(slot, -1))
                    .bounds(leftPos + s.x + 40, topPos + s.y + 8, 10, 9).build());
        }
    }

    private int maxFor(int slot) {
        ItemStack filter = menu.slots.get(slot).getItem();
        return Math.min(ExportBlockEntity.MAX_EXPORT_AMOUNT, filter.getMaxStackSize());
    }

    /** Arrows change by 1, or by 8 with Shift held. */
    private void step(int slot, int direction) {
        int amount = menu.getAmount(slot) + direction * (hasShiftDown() ? 8 : 1);
        amount = Math.max(1, Math.min(maxFor(slot), amount));
        send(slot, amount);
        boxes[slot].setValue(String.valueOf(amount));
    }

    private void send(int slot, int amount) {
        if (menu.slots.get(slot).getItem().isEmpty()) return;
        int clamped = Math.max(1, Math.min(maxFor(slot), amount));
        if (clamped == menu.getAmount(slot)) return;
        menu.setAmount(slot, clamped);
        PacketDistributor.sendToServer(new ExportAmountPayload(menu.getBlockPos(), slot, clamped));
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        bankButton.active = menu.isLinked();
        for (int i = 0; i < FILTERS; i++) {
            boolean used = !menu.slots.get(i).getItem().isEmpty();
            boxes[i].setEditable(used);
            ups[i].active = used;
            downs[i].active = used;
            String value = String.valueOf(menu.getAmount(i));
            if (!boxes[i].isFocused() && !boxes[i].getValue().equals(value)) {
                boxes[i].setValue(value);
            }
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        setFocused(null);
        for (EditBox box : boxes) {
            box.setFocused(false);
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        // While typing an amount, don't let inventory/hotbar keys act (Esc still closes)
        if (key != 256 && getFocused() instanceof EditBox box && box.isFocused()) {
            box.keyPressed(key, scanCode, modifiers);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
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
        g.drawString(font, title, 8, 5, 0x5CE69A, false);
        String bank = menu.isLinked()
                ? "Bank: " + GeneralMarketMenu.formatFragments(menu.getBankFragments())
                : "No market in range";
        g.drawString(font, bank, 8, 18, menu.isLinked() ? 0xF0F4F8 : 0xF59E0B, false);
        String status = menu.isBlocked() ? "Halted: village riot" : "Amounts are per second";
        g.drawString(font, status, 8, 99, menu.isBlocked() ? 0xF59E0B : 0x9AA5B1, false);
        g.drawString(font, playerInventoryTitle, 8, 108, 0x9AA5B1, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        renderTooltip(g, mouseX, mouseY);
    }
}
