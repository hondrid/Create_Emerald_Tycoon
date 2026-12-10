package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.EmeraldBankTarget;
import com.create.EmeraldTycoon.economy.EmeraldDenomination;
import com.create.EmeraldTycoon.menu.DenominationsMenu;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;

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
        return new DenominationTransactionPayload(
                buf.readBlockPos(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(DenominationTransactionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !(player.containerMenu instanceof DenominationsMenu menu)
                    || !menu.getBlockPos().equals(payload.targetPos)
                    || player.blockPosition().distSqr(payload.targetPos) > 64.0) {
                return;
            }

            EmeraldDenomination denom = EmeraldDenomination.byOrdinal(payload.denominationOrdinal);
            if (denom == null || payload.unitCount <= 0) {
                return;
            }

            EmeraldBankTarget target = EmeraldBankTarget.resolve(player.serverLevel(), payload.targetPos);
            if (target == null) {
                return;
            }

            long perUnit = denom.getFragmentsPerUnit();
            long requested = Math.min(payload.unitCount, 512);

            if (payload.deposit) {
                // Any mix of currency counts toward the deposit, not just this denomination
                long affordable = GeneralMarketMenu.countPlayerEmeraldFragments(player) / perUnit;
                long value = Math.min(requested, affordable) * perUnit;
                if (value > 0L) {
                    takeWithChange(player, denom, value);
                    target.addFragments(value);
                }
            } else {
                long units = Math.min(requested, target.getFragments() / perUnit);
                if (units > 0L && target.tryRemoveFragments(units * perUnit)) {
                    giveUnits(player, denom, units);
                }
            }

            player.inventoryMenu.sendAllDataToRemote();
            menu.syncBalanceToPlayer(player, target.getFragments(), target.isLinkedToVillage());
        });
    }

    /**
     * Takes exactly {@code value} fragments from the player and returns any change.
     * The chosen denomination is used first. The caller must check the player has enough.
     */
    private static void takeWithChange(ServerPlayer player, EmeraldDenomination preferred, long value) {
        Inventory inv = player.getInventory();

        // The enum is declared smallest to largest
        List<EmeraldDenomination> order = new ArrayList<>(List.of(EmeraldDenomination.values()));
        order.remove(preferred);
        order.add(0, preferred);

        long collected = 0L;
        for (EmeraldDenomination d : order) {
            for (int i = 0; i < inv.getContainerSize() && collected < value; i++) {
                ItemStack stack = inv.getItem(i);
                if (!d.matchesStack(stack)) {
                    continue;
                }
                long unit = d.getFragmentsPerUnit();
                long needed = (value - collected + unit - 1L) / unit; // round up
                int taken = (int) Math.min(stack.getCount(), needed);
                stack.shrink(taken);
                collected += taken * unit;
            }
        }

        EmeraldDenomination.breakdownFragments(collected - value)
                .forEach((d, count) -> giveUnits(player, d, count));
    }

    private static void giveUnits(ServerPlayer player, EmeraldDenomination denom, long count) {
        while (count > 0L) {
            ItemStack stack = denom.createStack((int) Math.min(count, 64L));
            count -= stack.getCount(); // read before add(), which empties the stack
            if (!player.getInventory().add(stack)) {
                player.drop(stack, false);
            }
        }
    }
}