package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Server -> client: the fee for ordering this many crafts of an item, or why it can't be ordered (problem). */
public record RequestQuotePayload(
        ResourceLocation item,
        int crafts,
        long fee,
        int resultCount,
        String problem
) implements CustomPacketPayload {

    public static final Type<RequestQuotePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "request_quote"));

    public static final StreamCodec<FriendlyByteBuf, RequestQuotePayload> STREAM_CODEC =
            StreamCodec.of(RequestQuotePayload::write, RequestQuotePayload::read);

    private static void write(FriendlyByteBuf buf, RequestQuotePayload p) {
        buf.writeResourceLocation(p.item);
        buf.writeVarInt(p.crafts);
        buf.writeVarLong(p.fee);
        buf.writeVarInt(p.resultCount);
        buf.writeUtf(p.problem != null ? p.problem : "");
    }

    private static RequestQuotePayload read(FriendlyByteBuf buf) {
        return new RequestQuotePayload(buf.readResourceLocation(), buf.readVarInt(), buf.readVarLong(),
                buf.readVarInt(), buf.readUtf());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(RequestQuotePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof ManagementMenu menu) {
                menu.setQuote(payload);
            }
        });
    }
}
