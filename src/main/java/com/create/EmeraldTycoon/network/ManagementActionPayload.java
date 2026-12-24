package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import com.create.EmeraldTycoon.menu.VillagerMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/**
 * Client -> server: tab changes, refreshes and "send me this villager's chronicle". Serves the Management block and
 * the villager menu; the villager menu always sends its own villager's profile, so REQUEST_PROFILE is not used there.
 */
public record ManagementActionPayload(ActionType action, int tab, UUID subject) implements CustomPacketPayload {

    public enum ActionType {
        SELECT_TAB,
        REFRESH,
        REQUEST_PROFILE
    }

    /** Used when the action does not concern a particular villager. */
    public static final UUID NO_SUBJECT = new UUID(0L, 0L);

    public static final Type<ManagementActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "management_action"));

    public static final StreamCodec<FriendlyByteBuf, ManagementActionPayload> STREAM_CODEC =
            StreamCodec.of(ManagementActionPayload::write, ManagementActionPayload::read);

    private static void write(FriendlyByteBuf buf, ManagementActionPayload payload) {
        buf.writeEnum(payload.action);
        buf.writeVarInt(payload.tab);
        buf.writeUUID(payload.subject);
    }

    private static ManagementActionPayload read(FriendlyByteBuf buf) {
        return new ManagementActionPayload(buf.readEnum(ActionType.class), buf.readVarInt(), buf.readUUID());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(ManagementActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            if (player.containerMenu instanceof VillagerMenu villagerMenu) {
                handleVillagerMenu(payload, player, villagerMenu);
                return;
            }
            if (!(player.containerMenu instanceof ManagementMenu menu) || !menu.stillValid(player)) {
                return;
            }
            ServerLevel level = player.serverLevel();
            BlockPos market = menu.getMarketPos();
            if (!level.isLoaded(market) || !(level.getBlockEntity(market) instanceof GeneralMarketBlockEntity marketBE)) {
                return;
            }

            VillageEconomy economy = marketBE.syncAndGetEconomy(level);   // null when the village is gone
            switch (payload.action) {
                case SELECT_TAB -> {
                    menu.setActiveTab(payload.tab);
                    menu.syncToPlayer(player, economy, level, "");
                }
                case REFRESH -> menu.syncToPlayer(player, economy, level, menu.getStatusMessage());
                case REQUEST_PROFILE -> menu.sendProfile(player, level, economy, payload.subject);
            }
        });
    }

    private static void handleVillagerMenu(ManagementActionPayload payload, ServerPlayer player, VillagerMenu menu) {
        if (!menu.stillValid(player)) {
            return;
        }
        ServerLevel level = player.serverLevel();
        BlockPos market = menu.getMarketPos();
        if (!level.isLoaded(market) || !(level.getBlockEntity(market) instanceof GeneralMarketBlockEntity marketBE)) {
            return;
        }
        VillageEconomy economy = marketBE.syncAndGetEconomy(level);
        switch (payload.action) {
            case SELECT_TAB -> {
                menu.setActiveTab(payload.tab);
                menu.syncToPlayer(player, economy, level, "");
            }
            case REFRESH -> menu.syncToPlayer(player, economy, level, menu.getStatusMessage());
            case REQUEST_PROFILE -> { }
        }
    }
}
