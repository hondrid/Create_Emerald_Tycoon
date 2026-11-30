package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.block.entity.EmeraldBankTarget;
import com.create.EmeraldTycoon.network.BalanceSyncPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;

public class DenominationsMenu extends AbstractContainerMenu {
    private final BlockPos blockPos;
    private long syncedFragments;
    private boolean linkedToVillage;

    public DenominationsMenu(int containerId, Inventory playerInventory, FriendlyByteBuf extraData) {
        this(
                containerId,
                playerInventory,
                extraData.readBlockPos(),
                extraData.readLong(),
                extraData.readBoolean()
        );
    }

    public DenominationsMenu(
            int containerId,
            Inventory playerInventory,
            BlockPos blockPos,
            long initialFragments,
            boolean linkedToVillage
    ) {
        // Replace null with ModMenuTypes.DENOMINATIONS_MENU.get() once registered
        super(resolveMenuType(), containerId);
        this.blockPos = blockPos.immutable();
        this.syncedFragments = Math.max(0L, initialFragments);
        this.linkedToVillage = linkedToVillage;

        addPlayerInventorySlots(playerInventory);

        if (playerInventory.player instanceof ServerPlayer serverPlayer && serverPlayer.level() instanceof ServerLevel serverLevel) {
            EmeraldBankTarget target = EmeraldBankTarget.resolve(serverLevel, this.blockPos);
            if (target != null) {
                syncBalanceToPlayer(serverPlayer, target.getFragments(), target.isLinkedToVillage());
            }
        }
        
        
    }

    @Nullable
    private static MenuType<DenominationsMenu> resolveMenuType() {
        return com.create.EmeraldTycoon.registry.ModMenuTypes.DENOMINATIONS_MENU != null
                ? com.create.EmeraldTycoon.registry.ModMenuTypes.DENOMINATIONS_MENU.get()
                : null;
    }

    private void addPlayerInventorySlots(Inventory playerInventory) {
        int invTop = 132;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                this.addSlot(new Slot(playerInventory, col + row * 9 + 9, 8 + col * 18, invTop + row * 18));
            }
        }
        int hotbarTop = 190;
        for (int col = 0; col < 9; col++) {
            this.addSlot(new Slot(playerInventory, col, 8 + col * 18, hotbarTop));
        }
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }

    public long getSyncedFragments() {
        return syncedFragments;
    }

    public boolean isLinkedToVillage() {
        return linkedToVillage;
    }

    public void updateClientBalance(long fragments, boolean linked) {
        this.syncedFragments = Math.max(0L, fragments);
        this.linkedToVillage = linked;
    }

    public void syncBalanceToPlayer(ServerPlayer player, long fragments, boolean linked) {
        this.syncedFragments = Math.max(0L, fragments);
        this.linkedToVillage = linked;
        PacketDistributor.sendToPlayer(player, new BalanceSyncPayload(blockPos, this.syncedFragments, this.linkedToVillage));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        ItemStack result = ItemStack.EMPTY;
        Slot slot = this.slots.get(index);
        if (slot != null && slot.hasItem()) {
            ItemStack stack = slot.getItem();
            result = stack.copy();
            int playerSlotsCount = 36;
            if (index < 27) {
                if (!this.moveItemStackTo(stack, 27, playerSlotsCount, false)) {
                    return ItemStack.EMPTY;
                }
            } else if (index < playerSlotsCount) {
                if (!this.moveItemStackTo(stack, 0, 27, false)) {
                    return ItemStack.EMPTY;
                }
            }
            if (stack.isEmpty()) {
                slot.set(ItemStack.EMPTY);
            } else {
                slot.setChanged();
            }
        }
        return result;
    }

    @Override
    public boolean stillValid(Player player) {
        return player.blockPosition().distSqr(blockPos) <= 64.0;
    }
}