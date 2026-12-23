package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.diplomacy.MapService;
import com.create.EmeraldTycoon.diplomacy.MapTile;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Client -> server: asks for one tile of the route map. */
public record DiplomacyMapRequestPayload(MapTile.Key tile) implements CustomPacketPayload {

    public static final Type<DiplomacyMapRequestPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "diplomacy_map_request"));

    public static final StreamCodec<FriendlyByteBuf, DiplomacyMapRequestPayload> STREAM_CODEC =
            StreamCodec.of((buf, p) -> writeKey(buf, p.tile), buf -> new DiplomacyMapRequestPayload(readKey(buf)));

    static void writeKey(FriendlyByteBuf buf, MapTile.Key key) {
        buf.writeByte(key.level());
        buf.writeInt(key.x());
        buf.writeInt(key.z());
    }

    static MapTile.Key readKey(FriendlyByteBuf buf) {
        return new MapTile.Key(buf.readByte(), buf.readInt(), buf.readInt());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(DiplomacyMapRequestPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player
                    && player.containerMenu instanceof DiplomacyMenu menu && menu.stillValid(player)) {
                MapService.request(player, menu, payload.tile);
            }
        });
    }
}
