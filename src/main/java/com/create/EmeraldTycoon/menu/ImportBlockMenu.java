package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.block.entity.CoinInventory;
import com.create.EmeraldTycoon.block.entity.ImportBlockEntity;
import com.create.EmeraldTycoon.registry.ModBlocks;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.SlotItemHandler;

public class ImportBlockMenu extends AbstractContainerMenu {
    private static final int COINS = CoinInventory.SLOTS;

    private final BlockPos pos;
    private final Player player;
    private final ImportBlockEntity blockEntity;
    private final ContainerData data = new SimpleContainerData(1);
    private int ticks = 0;

    public ImportBlockMenu(int id, Inventory inv, FriendlyByteBuf buf) {
        this(id, inv, buf.readBlockPos());
    }

    public ImportBlockMenu(int id, Inventory inv, BlockPos pos) {
        super(ModMenuTypes.IMPORT_BLOCK_MENU.get(), id);
        this.pos = pos;
        this.player = inv.player;
        this.blockEntity = !inv.player.level().isClientSide
                && inv.player.level().getBlockEntity(pos) instanceof ImportBlockEntity be ? be : null;
        CoinInventory coins = blockEntity != null ? blockEntity.getCoins() : new CoinInventory(() -> {});

        for (int i = 0; i < COINS; i++) {
            addSlot(new SlotItemHandler(coins, i, 8 + i * 18, 36));
        }
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(inv, col + row * 9 + 9, 8 + col * 18, 84 + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(inv, col, 8 + col * 18, 142));
        }
        addDataSlots(data);
    }

    public boolean isLinked() {
        return data.get(0) == 1;
    }

    /** Total value of the coins shown in the block's slots. */
    public long getCoinFragments() {
        long total = 0L;
        for (int i = 0; i < COINS; i++) {
            ItemStack stack = slots.get(i).getItem();
            total += com.create.EmeraldTycoon.economy.EmeraldDenomination.resolveFragmentValue(stack.getItem()) * stack.getCount();
        }
        return total;
    }

    @Override
    public void broadcastChanges() {
        if (blockEntity != null && player.level() instanceof net.minecraft.server.level.ServerLevel level && ticks++ % 20 == 0) {
            data.set(0, blockEntity.isLinked(level) ? 1 : 0);
        }
        super.broadcastChanges();
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        boolean moved = index < COINS
                ? moveItemStackTo(stack, COINS, slots.size(), true)
                : moveItemStackTo(stack, 0, COINS, false);
        if (!moved) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        if (blockEntity != null) blockEntity.setChanged();
        return copy;
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (blockEntity != null) blockEntity.setChanged();
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(ContainerLevelAccess.create(player.level(), pos), player, ModBlocks.IMPORT_BLOCK.get());
    }
}
