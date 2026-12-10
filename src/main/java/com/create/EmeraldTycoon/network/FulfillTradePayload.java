package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.TradeFulfillment;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/** Client -> server: "run offer #offerIndex of this villager, up to `times` times". */
public record FulfillTradePayload(
        BlockPos marketPos,
        UUID villagerId,
        int offerIndex,
        int times
) implements CustomPacketPayload {

    public static final int MAX_TIMES = 16;

    public static final Type<FulfillTradePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "fulfill_trade"));

    public static final StreamCodec<FriendlyByteBuf, FulfillTradePayload> STREAM_CODEC =
            StreamCodec.of(FulfillTradePayload::write, FulfillTradePayload::read);

    private static void write(FriendlyByteBuf buf, FulfillTradePayload payload) {
        buf.writeBlockPos(payload.marketPos);
        buf.writeUUID(payload.villagerId);
        buf.writeVarInt(payload.offerIndex);
        buf.writeVarInt(payload.times);
    }

    private static FulfillTradePayload read(FriendlyByteBuf buf) {
        return new FulfillTradePayload(buf.readBlockPos(), buf.readUUID(), buf.readVarInt(), buf.readVarInt());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(FulfillTradePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (!(player.containerMenu instanceof GeneralMarketMenu menu)
                    || !menu.getMarketPos().equals(payload.marketPos)
                    || menu.getActiveTab() != GeneralMarketMenu.TAB_TRADES) {
                return;
            }
            if (!(player.level() instanceof ServerLevel level)) {
                return;
            }
            BlockPos pos = payload.marketPos.immutable();
            if (!level.isLoaded(pos) || player.blockPosition().distSqr(pos) > 64.0) {
                return;
            }
            if (!(level.getBlockEntity(pos) instanceof GeneralMarketBlockEntity marketBE)) {
                return;
            }

            VillageEconomy economy = marketBE.syncAndGetEconomy(level);   // may be null for an unlinked market
            int times = Mth.clamp(payload.times, 1, MAX_TIMES);
            String status = TradeFulfillment.fulfill(level, player, pos, economy, payload.villagerId, payload.offerIndex, times);
            menu.syncToPlayer(player, economy, level, status);
        });
    }
}
