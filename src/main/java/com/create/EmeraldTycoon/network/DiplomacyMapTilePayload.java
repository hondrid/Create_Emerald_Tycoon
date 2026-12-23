package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.diplomacy.MapTile;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Server -> client: one painted tile of the route map. */
public record DiplomacyMapTilePayload(MapTile.Key tile, byte[] pixels) implements CustomPacketPayload {

    public static final Type<DiplomacyMapTilePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "diplomacy_map_tile"));

    public static final StreamCodec<FriendlyByteBuf, DiplomacyMapTilePayload> STREAM_CODEC =
            StreamCodec.of((buf, p) -> {
                DiplomacyMapRequestPayload.writeKey(buf, p.tile);
                buf.writeByteArray(p.pixels);
            }, buf -> new DiplomacyMapTilePayload(DiplomacyMapRequestPayload.readKey(buf),
                    buf.readByteArray(MapTile.SIZE * MapTile.SIZE)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(DiplomacyMapTilePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof DiplomacyMenu menu
                    && payload.pixels.length == MapTile.SIZE * MapTile.SIZE) {
                menu.addMapTile(payload);
            }
        });
    }
}
