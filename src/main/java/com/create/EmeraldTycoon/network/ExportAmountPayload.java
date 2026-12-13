package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.ExportBlockEntity;
import com.create.EmeraldTycoon.menu.ExportBlockMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Client -> server: set the per-second amount of one export filter. */
public record ExportAmountPayload(BlockPos pos, int slot, int amount) implements CustomPacketPayload {

    public static final Type<ExportAmountPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "export_amount"));

    public static final StreamCodec<FriendlyByteBuf, ExportAmountPayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBlockPos(p.pos);
                buf.writeVarInt(p.slot);
                buf.writeVarInt(p.amount);
            },
            buf -> new ExportAmountPayload(buf.readBlockPos(), buf.readVarInt(), buf.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(ExportAmountPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Player player = context.player();
            if (player.containerMenu instanceof ExportBlockMenu menu
                    && menu.getBlockPos().equals(payload.pos)
                    && menu.stillValid(player)
                    && player.level().getBlockEntity(payload.pos) instanceof ExportBlockEntity export) {
                int max = Math.max(1, export.getFilterItem(payload.slot).getMaxStackSize());
                export.setFilterAmount(payload.slot, Math.min(payload.amount, max));
            }
        });
    }
}
