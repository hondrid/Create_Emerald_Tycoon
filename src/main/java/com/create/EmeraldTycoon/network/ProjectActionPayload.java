package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.menu.ProjectMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/** Client -> server: 0 move up, 1 move down, 2 remove (subject = project), 3 toggle builder (subject = villager). */
public record ProjectActionPayload(int action, UUID subject) implements CustomPacketPayload {

    public static final Type<ProjectActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "project_action"));

    public static final StreamCodec<FriendlyByteBuf, ProjectActionPayload> STREAM_CODEC =
            StreamCodec.of((buf, p) -> {
                buf.writeVarInt(p.action);
                buf.writeUUID(p.subject);
            }, buf -> new ProjectActionPayload(buf.readVarInt(), buf.readUUID()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(ProjectActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player
                    && player.containerMenu instanceof ProjectMenu menu
                    && menu.stillValid(player)) {
                menu.handle(player, payload.action, payload.subject);
            }
        });
    }
}
