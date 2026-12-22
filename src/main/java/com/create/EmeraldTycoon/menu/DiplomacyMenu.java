package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.network.DiplomacySyncPayload;
import com.create.EmeraldTycoon.registry.ModBlocks;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;

/** Menu of the Village Diplomacy Block. No item slots; the server pushes the data. */
public class DiplomacyMenu extends AbstractContainerMenu {
    private final BlockPos blockPos;
    private final BlockPos marketPos;

    // client side
    @Nullable
    private DiplomacySyncPayload data;
    private int departures = 0;

    // server side
    private String status = "";

    public DiplomacyMenu(int containerId, Inventory playerInventory, FriendlyByteBuf buf) {
        this(containerId, playerInventory, buf.readBlockPos(), buf.readBlockPos());
    }

    public DiplomacyMenu(int containerId, Inventory playerInventory, BlockPos blockPos, BlockPos marketPos) {
        super(ModMenuTypes.DIPLOMACY_MENU.get(), containerId);
        this.blockPos = blockPos.immutable();
        this.marketPos = marketPos.immutable();
    }

    public void applyClientSync(DiplomacySyncPayload payload) {
        this.data = payload;
        if (payload.departed()) {
            departures++;
        }
    }

    @Nullable
    public DiplomacySyncPayload getData() {
        return data;
    }

    /** Goes up each time the server accepts an order, so the screen can leave the wizard. */
    public int getDepartures() {
        return departures;
    }

    public BlockPos getBlockPos() {
        return blockPos;
    }

    public BlockPos getMarketPos() {
        return marketPos;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(ContainerLevelAccess.create(player.level(), blockPos), player, ModBlocks.DIPLOMACY_BLOCK.get());
    }
}
