package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.EmeraldBankTarget;
import com.create.EmeraldTycoon.economy.EmeraldDenomination;
import com.create.EmeraldTycoon.menu.DenominationsMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record DenominationTransactionPayload(
        BlockPos targetPos,
        int denominationOrdinal,
        int unitCount,
        boolean deposit
) implements CustomPacketPayload {

    public static final Type<DenominationTransactionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "denomination_transaction"));

    public static final StreamCodec<FriendlyByteBuf, DenominationTransactionPayload> STREAM_CODEC =
            StreamCodec.of(DenominationTransactionPayload::write, DenominationTransactionPayload::read);

    private static void write(FriendlyByteBuf buf, DenominationTransactionPayload payload) {
        buf.writeBlockPos(payload.targetPos);
        buf.writeVarInt(payload.denominationOrdinal);
        buf.writeVarInt(payload.unitCount);
        buf.writeBoolean(payload.deposit);
    }

    private static DenominationTransactionPayload read(FriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        int ordinal = buf.readVarInt();
        int count = buf.readVarInt();
        boolean deposit = buf.readBoolean();
        return new DenominationTransactionPayload(pos, ordinal, count, deposit);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(DenominationTransactionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!(player.containerMenu instanceof DenominationsMenu menu)) {
                return;
            }
            if (!menu.getBlockPos().equals(payload.targetPos)) {
                return;
            }
            if (player.blockPosition().distSqr(payload.targetPos) > 64.0) {
                return;
            }

            EmeraldDenomination denom = EmeraldDenomination.byOrdinal(payload.denominationOrdinal);
            if (denom == null || payload.unitCount <= 0) {
                return;
            }

            if (!(player.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
                return;
            }

            EmeraldBankTarget target = EmeraldBankTarget.resolve(serverLevel, payload.targetPos);
            if (target == null) {
                return;
            }

            int units = Math.min(payload.unitCount, 512);
            long totalFragments = denom.fragmentsPerUnit() * (long) units;
            Inventory inv = player.getInventory();

            if (payload.deposit) {
                int availableUnits = countMatchingUnits(inv, denom);
                int toTake = Math.min(units, availableUnits);
                if (toTake <= 0) {
                    menu.syncBalanceToPlayer(player, target.getFragments(), target.isLinkedToVillage());
                    return;
                }
                removeMatchingUnits(inv, denom, toTake);
                target.addFragments(denom.fragmentsPerUnit() * (long) toTake);
            } else {
                long currentFragments = target.getFragments();
                long maxAffordableUnits = denom.fragmentsPerUnit() > 0L
                        ? currentFragments / denom.fragmentsPerUnit()
                        : 0L;
                int toWithdraw = (int) Math.min((long) units, maxAffordableUnits);
                if (toWithdraw <= 0) {
                    menu.syncBalanceToPlayer(player, currentFragments, target.isLinkedToVillage());
                    return;
                }

                long cost = denom.fragmentsPerUnit() * (long) toWithdraw;
                if (!target.tryRemoveFragments(cost)) {
                    menu.syncBalanceToPlayer(player, target.getFragments(), target.isLinkedToVillage());
                    return;
                }

                giveUnitsToPlayer(player, denom, toWithdraw, cost, target);
            }

            player.inventoryMenu.broadcastChanges();
            menu.syncBalanceToPlayer(player, target.getFragments(), target.isLinkedToVillage());
        });
    }

    private static int countMatchingUnits(Inventory inv, EmeraldDenomination denom) {
        int total = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (denom.matchesStack(stack)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    private static void removeMatchingUnits(Inventory inv, EmeraldDenomination denom, int unitsToRemove) {
        int remaining = unitsToRemove;
        for (int i = 0; i < inv.getContainerSize() && remaining > 0; i++) {
            ItemStack stack = inv.getItem(i);
            if (denom.matchesStack(stack)) {
                int taken = Math.min(stack.getCount(), remaining);
                stack.shrink(taken);
                remaining -= taken;
            }
        }
    }

    private static void giveUnitsToPlayer(
            ServerPlayer player,
            EmeraldDenomination denom,
            int units,
            long refundedIfUnsuccessful,
            EmeraldBankTarget target
    ) {
        int remaining = units;
        int maxStack = Math.max(1, denom.resolveItem().getDefaultMaxStackSize());
        int delivered = 0;

        while (remaining > 0) {
            int chunk = Math.min(maxStack, remaining);
            ItemStack stack = denom.createStack(chunk);
            boolean inserted = player.getInventory().add(stack);
            if (!inserted && !stack.isEmpty()) {
                player.drop(stack, false);
            }
            delivered += chunk;
            remaining -= chunk;
        }

        if (delivered < units) {
            long undeliveredFragments = (long) (units - delivered) * denom.fragmentsPerUnit();
            target.addFragments(undeliveredFragments);
        }
    }
}