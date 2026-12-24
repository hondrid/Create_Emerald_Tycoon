package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.SpecialOrders;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.economy.VillagerWishes;
import com.create.EmeraldTycoon.menu.VillagerMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/**
 * Client -> server, from the Requests tab of the villager menu: order a special item from a villager, cancel an order that has not
 * started, or hand a villager the item they wished for. Fields an action does not use carry placeholders.
 */
public record RequestActionPayload(
        ActionType action,
        UUID villagerId,
        String offerKey,
        UUID orderId
) implements CustomPacketPayload {

    public enum ActionType {
        ORDER,
        CANCEL,
        GIVE
    }

    private static final UUID NONE = new UUID(0L, 0L);

    public static RequestActionPayload order(UUID villagerId, String offerKey) {
        return new RequestActionPayload(ActionType.ORDER, villagerId, offerKey, NONE);
    }

    public static RequestActionPayload cancel(UUID orderId) {
        return new RequestActionPayload(ActionType.CANCEL, NONE, "", orderId);
    }

    public static RequestActionPayload give(UUID villagerId) {
        return new RequestActionPayload(ActionType.GIVE, villagerId, "", NONE);
    }

    public static final Type<RequestActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "request_action"));

    public static final StreamCodec<FriendlyByteBuf, RequestActionPayload> STREAM_CODEC =
            StreamCodec.of(RequestActionPayload::write, RequestActionPayload::read);

    private static void write(FriendlyByteBuf buf, RequestActionPayload p) {
        buf.writeEnum(p.action);
        buf.writeUUID(p.villagerId);
        buf.writeUtf(p.offerKey, 512);
        buf.writeUUID(p.orderId);
    }

    private static RequestActionPayload read(FriendlyByteBuf buf) {
        return new RequestActionPayload(buf.readEnum(ActionType.class), buf.readUUID(), buf.readUtf(512), buf.readUUID());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(RequestActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !(player.containerMenu instanceof VillagerMenu menu)
                    || !menu.stillValid(player)) {
                return;
            }
            ServerLevel level = player.serverLevel();
            BlockPos market = menu.getMarketPos();
            if (!level.isLoaded(market) || !(level.getBlockEntity(market) instanceof GeneralMarketBlockEntity marketBE)) {
                return;
            }
            VillageEconomy economy = marketBE.syncAndGetEconomy(level);
            if (economy == null) {
                menu.syncToPlayer(player, null, level, "No linked village.");
                return;
            }

            String status;
            if (payload.action == ActionType.CANCEL) {
                status = SpecialOrders.cancel(level, player, economy, payload.orderId);
            } else {
                // The villager is whoever the menu is open for, whatever the packet says
                Villager villager = VillagerRoster.find(level, market, menu.getVillagerId());
                if (villager == null) {
                    status = "That villager isn't nearby any more.";
                } else if (payload.action == ActionType.ORDER) {
                    status = SpecialOrders.place(level, player, economy, villager, payload.offerKey);
                } else {
                    status = VillagerWishes.give(level, player, economy, villager);
                }
            }
            menu.syncToPlayer(player, economy, level, status);
        });
    }
}
