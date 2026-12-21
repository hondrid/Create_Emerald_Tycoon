package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.diplomacy.DiplomacyService;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/** Client -> server: refresh the screen, or call off a trip that hasn't left yet. */
public record DiplomacyActionPayload(Action action, UUID subject) implements CustomPacketPayload {

    public enum Action {
        /** subject: the destination whose stock should be listed, or {@link #NONE}. */
        REFRESH,
        /** subject: the trip. */
        CANCEL
    }

    public static final UUID NONE = new UUID(0L, 0L);

    public static final Type<DiplomacyActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "diplomacy_action"));

    public static final StreamCodec<FriendlyByteBuf, DiplomacyActionPayload> STREAM_CODEC =
            StreamCodec.of((buf, p) -> {
                buf.writeEnum(p.action);
                buf.writeUUID(p.subject);
            }, buf -> new DiplomacyActionPayload(buf.readEnum(Action.class), buf.readUUID()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(DiplomacyActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !(player.containerMenu instanceof DiplomacyMenu menu)
                    || !menu.stillValid(player)) {
                return;
            }
            switch (payload.action) {
                case REFRESH -> DiplomacyService.sync(player, menu, payload.subject, menu.getStatus(), false);
                case CANCEL -> DiplomacyService.cancel(player, menu, payload.subject);
            }
        });
    }
}
