package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.CraftingRequests;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/**
 * Client -> server, from the Requests tab: place an order, cancel one, or ask what an order would cost.
 * Fields an action does not use carry placeholders.
 */
public record RequestActionPayload(
        ActionType action,
        UUID villagerId,
        ResourceLocation item,
        int crafts,
        UUID requestId
) implements CustomPacketPayload {

    public enum ActionType {
        SUBMIT,
        CANCEL,
        QUOTE
    }

    private static final UUID NONE = new UUID(0L, 0L);
    private static final ResourceLocation NO_ITEM = ResourceLocation.withDefaultNamespace("air");

    public static RequestActionPayload submit(UUID villagerId, ResourceLocation item, int crafts) {
        return new RequestActionPayload(ActionType.SUBMIT, villagerId, item, crafts, NONE);
    }

    public static RequestActionPayload cancel(UUID requestId) {
        return new RequestActionPayload(ActionType.CANCEL, NONE, NO_ITEM, 1, requestId);
    }

    public static RequestActionPayload quote(ResourceLocation item, int crafts) {
        return new RequestActionPayload(ActionType.QUOTE, NONE, item, crafts, NONE);
    }

    public static final Type<RequestActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "request_action"));

    public static final StreamCodec<FriendlyByteBuf, RequestActionPayload> STREAM_CODEC =
            StreamCodec.of(RequestActionPayload::write, RequestActionPayload::read);

    private static void write(FriendlyByteBuf buf, RequestActionPayload p) {
        buf.writeEnum(p.action);
        buf.writeUUID(p.villagerId);
        buf.writeResourceLocation(p.item);
        buf.writeVarInt(p.crafts);
        buf.writeUUID(p.requestId);
    }

    private static RequestActionPayload read(FriendlyByteBuf buf) {
        return new RequestActionPayload(buf.readEnum(ActionType.class), buf.readUUID(),
                buf.readResourceLocation(), buf.readVarInt(), buf.readUUID());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(RequestActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !(player.containerMenu instanceof ManagementMenu menu)
                    || !menu.stillValid(player)) {
                return;
            }
            ServerLevel level = player.serverLevel();
            BlockPos market = menu.getMarketPos();
            if (!level.isLoaded(market) || !(level.getBlockEntity(market) instanceof GeneralMarketBlockEntity marketBE)) {
                return;
            }

            if (payload.action == ActionType.QUOTE) {
                CraftingRequests.Quote quote = CraftingRequests.quote(level, payload.item, payload.crafts);
                PacketDistributor.sendToPlayer(player, new RequestQuotePayload(
                        payload.item, payload.crafts, quote.fee(), quote.resultCount(), quote.problem()));
                return;
            }

            VillageEconomy economy = marketBE.syncAndGetEconomy(level);
            if (economy == null) {
                menu.syncToPlayer(player, null, level, "No linked village.");
                return;
            }
            String status;
            if (payload.action == ActionType.SUBMIT) {
                Villager villager = VillagerRoster.find(level, market, payload.villagerId);
                status = villager == null
                        ? "That villager isn't nearby any more."
                        : CraftingRequests.place(level, player, economy, villager, payload.item, payload.crafts);
            } else {
                status = CraftingRequests.cancel(level, player, economy, payload.requestId);
            }
            menu.syncToPlayer(player, economy, level, status);
        });
    }
}
