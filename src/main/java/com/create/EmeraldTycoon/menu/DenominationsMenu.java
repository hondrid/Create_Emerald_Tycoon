package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.block.entity.EmeraldBankTarget;
import com.create.EmeraldTycoon.network.BalanceSyncPayload;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;

public class DenominationsMenu extends AbstractContainerMenu {
    private static final int MAIN_INV_SLOTS = 27;
    private static final int TOTAL_PLAYER_SLOTS = 36;

    private final BlockPos blockPos;
    private long syncedFragments;
    private boolean linkedToVillage;
    private final Player viewer;
    private boolean balanceSent = false;

    public DenominationsMenu(int containerId, Inventory playerInventory, FriendlyByteBuf extraData) {
        this(
                containerId,
                playerInventory,
                extraData.readBlockPos()
        );
    }

    public DenominationsMenu(
            int containerId,
            Inventory playerInventory,
            BlockPos blockPos
    ) {
        super(ModMenuTypes.DENOMINATIONS_MENU.get(), containerId);
        this.blockPos = blockPos != null ? blockPos.immutable() : BlockPos.ZERO;


        this.viewer = playerInventory.player;
    }

    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (!balanceSent && viewer instanceof ServerPlayer serverPlayer && serverPlayer.level() instanceof ServerLevel serverLevel) {
            balanceSent = true;
            @Nullable EmeraldBankTarget target = EmeraldBankTarget.resolve(serverLevel, this.blockPos);
            if (target != null) {
                syncBalanceToPlayer(serverPlayer, target.getFragments(), target.isLinkedToVillage());
            }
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
        if (index < 0 || index >= this.slots.size()) {
            return ItemStack.EMPTY;
        }
        Slot slot = this.slots.get(index);
        if (slot == null || !slot.hasItem()) {
            return ItemStack.EMPTY;
        }

        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();

        if (index < MAIN_INV_SLOTS) {
            if (!this.moveItemStackTo(stack, MAIN_INV_SLOTS, TOTAL_PLAYER_SLOTS, false)) {
                return ItemStack.EMPTY;
            }
        } else if (index < TOTAL_PLAYER_SLOTS) {
            if (!this.moveItemStackTo(stack, 0, MAIN_INV_SLOTS, false)) {
                return ItemStack.EMPTY;
            }
        }

        if (stack.isEmpty()) {
            slot.set(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        slot.onTake(player, stack);
        return copy;
    }

    @Override
    public boolean stillValid(Player player) {
        return player.blockPosition().distSqr(blockPos) <= 64.0;
    }
}