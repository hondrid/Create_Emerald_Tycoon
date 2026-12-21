package com.create.EmeraldTycoon.menu;

import com.create.EmeraldTycoon.block.entity.ExportBlockEntity;
import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.VillageNeeds;
import com.create.EmeraldTycoon.network.BalanceSyncPayload;
import com.create.EmeraldTycoon.registry.ModBlocks;
import com.create.EmeraldTycoon.registry.ModMenuTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import com.create.EmeraldTycoon.block.entity.CoinInventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.SlotItemHandler;
import net.neoforged.neoforge.network.PacketDistributor;

public class ExportBlockMenu extends AbstractContainerMenu {
    private static final int FILTERS = ExportBlockEntity.FILTER_SLOTS;
    private static final int COINS = CoinInventory.SLOTS;
    private static final int LINKED = FILTERS;
    private static final int BLOCKED = FILTERS + 1;

    private final BlockPos pos;
    private final Player player;
    private final ExportBlockEntity blockEntity;
    private final SimpleContainer filters = new SimpleContainer(FILTERS);
    private final ContainerData data = new SimpleContainerData(FILTERS + 2);
    private long bankFragments = 0L;
    private int ticks = 0;

    public ExportBlockMenu(int id, Inventory inv, FriendlyByteBuf buf) {
        this(id, inv, buf.readBlockPos());
    }

    public ExportBlockMenu(int id, Inventory inv, BlockPos pos) {
        super(ModMenuTypes.EXPORT_BLOCK_MENU.get(), id);
        this.pos = pos;
        this.player = inv.player;
        this.blockEntity = !inv.player.level().isClientSide
                && inv.player.level().getBlockEntity(pos) instanceof ExportBlockEntity be ? be : null;
        CoinInventory coins = blockEntity != null ? blockEntity.getCoins() : new CoinInventory(() -> {});

        // 3x3 grid of ghost slots, each followed on screen by its amount field and arrows
        for (int i = 0; i < FILTERS; i++) {
            if (blockEntity != null) filters.setItem(i, blockEntity.getFilterItem(i).copy());
            addSlot(new Slot(filters, i, 10 + (i % 3) * 54, 33 + (i / 3) * 22) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    return false;
                }

                @Override
                public boolean mayPickup(Player player) {
                    return false;
                }
            });
        }
        for (int i = 0; i < COINS; i++) {
            addSlot(new SlotItemHandler(coins, i, 8 + i * 18, 102));
        }
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(inv, col + row * 9 + 9, 8 + col * 18, 142 + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(inv, col, 8 + col * 18, 200));
        }
        addDataSlots(data);
    }

    public BlockPos getBlockPos() {
        return pos;
    }

    public int getAmount(int slot) {
        return Math.max(1, data.get(slot));
    }

    public void setAmount(int slot, int amount) {
        data.set(slot, amount);
    }

    public boolean isLinked() {
        return data.get(LINKED) == 1;
    }

    public boolean isBlocked() {
        return data.get(BLOCKED) == 1;
    }

    public long getBankFragments() {
        return bankFragments;
    }

    public void setBankFragments(long fragments) {
        this.bankFragments = fragments;
    }

    /** Total value of the coins stored in the export block's slots. */
    public long getCoinFragments() {
        long total = 0L;
        for (int i = FILTERS; i < FILTERS + COINS; i++) {
            ItemStack stack = slots.get(i).getItem();
            total += com.create.EmeraldTycoon.economy.EmeraldDenomination.resolveFragmentValue(stack.getItem()) * stack.getCount();
        }
        return total;
    }

    private void setFilter(int slot, ItemStack stack) {
        ItemStack ghost = ItemData.filterGhost(stack);
        if (ItemStack.matches(filters.getItem(slot), ghost)) return;
        filters.setItem(slot, ghost);
        data.set(slot, 1);
        if (blockEntity != null) {
            blockEntity.setFilterItem(slot, ghost);
        }
    }

    @Override
    public void clicked(int slotId, int button, ClickType clickType, Player player) {
        if (slotId >= 0 && slotId < FILTERS) {
            if (clickType == ClickType.PICKUP) {
                setFilter(slotId, getCarried()); // empty cursor clears
            }
            return;
        }
        super.clicked(slotId, button, clickType, player);
    }

    /** Shift-click moves currency to coin slots, or adds items to the first free filter. */
    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < FILTERS) return ItemStack.EMPTY;
        if (index < FILTERS + COINS) {
            Slot slot = slots.get(index);
            if (!slot.hasItem()) return ItemStack.EMPTY;
            ItemStack stack = slot.getItem();
            ItemStack copy = stack.copy();
            if (!moveItemStackTo(stack, FILTERS + COINS, slots.size(), true)) return ItemStack.EMPTY;
            if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
            else slot.setChanged();
            if (blockEntity != null) blockEntity.setChanged();
            return copy;
        }
        ItemStack stack = slots.get(index).getItem();
        if (!stack.isEmpty() && VillageNeeds.isCurrency(stack)) {
            if (moveItemStackTo(stack, FILTERS, FILTERS + COINS, false)) {
                if (blockEntity != null) blockEntity.setChanged();
            }
            return ItemStack.EMPTY;
        }
        int free = -1;
        for (int i = 0; i < FILTERS; i++) {
            if (ItemStack.isSameItemSameComponents(filters.getItem(i), ItemData.filterGhost(stack))) return ItemStack.EMPTY;
            if (free < 0 && filters.getItem(i).isEmpty()) free = i;
        }
        if (free >= 0 && !stack.isEmpty()) setFilter(free, stack);
        return ItemStack.EMPTY;
    }

    @Override
    public void broadcastChanges() {
        if (blockEntity != null && player instanceof ServerPlayer serverPlayer && player.level() instanceof ServerLevel level) {
            for (int i = 0; i < FILTERS; i++) {
                data.set(i, blockEntity.getFilterAmount(i));
            }
            if (ticks++ % 20 == 0) {
                boolean linked = blockEntity.isLinked(level);
                long bank = linked ? blockEntity.getAvailableFragments(level) : 0L;
                data.set(LINKED, linked ? 1 : 0);
                data.set(BLOCKED, blockEntity.areExportsBlocked(level) ? 1 : 0);
                PacketDistributor.sendToPlayer(serverPlayer, new BalanceSyncPayload(pos, bank, linked));
            }
        }
        super.broadcastChanges();
    }

    @Override
    public void removed(Player player) {
        super.removed(player);
        if (blockEntity != null) blockEntity.setChanged();
    }

    @Override
    public boolean stillValid(Player player) {
        return stillValid(ContainerLevelAccess.create(player.level(), pos), player, ModBlocks.EXPORT_BLOCK.get());
    }
}
