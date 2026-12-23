package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.diplomacy.DiplomacyService;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.StockLine;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Client -> server: the finished order for a caravan or a migration. {@code train} only counts with
 * {@code byTrain}, and is {@link DiplomacyActionPayload#NONE} for any train on the line. With {@code autoRoute}
 * the server works out the way between the waypoints in {@code route}.
 */
public record DiplomacySendPayload(
        boolean caravan,
        UUID destination,
        List<UUID> villagers,
        List<UUID> animals,
        List<StockLine> cargo,
        int emeralds,
        List<StockLine> wants,
        List<BlockPos> route,
        boolean byTrain,
        UUID train,
        boolean autoRoute
) implements CustomPacketPayload {

    public static final int MAX_VILLAGERS = 16;
    public static final int MAX_ANIMALS = 8;
    public static final int MAX_CARGO_LINES = 27;
    public static final int MAX_WANT_LINES = 9;
    public static final int MAX_ROUTE_POINTS = 16;

    public static final Type<DiplomacySendPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "diplomacy_send"));

    public static final StreamCodec<RegistryFriendlyByteBuf, DiplomacySendPayload> STREAM_CODEC =
            StreamCodec.of(DiplomacySendPayload::write, DiplomacySendPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, DiplomacySendPayload p) {
        buf.writeBoolean(p.caravan);
        buf.writeUUID(p.destination);
        writeIds(buf, p.villagers, MAX_VILLAGERS);
        writeIds(buf, p.animals, MAX_ANIMALS);
        writeLines(buf, p.cargo, MAX_CARGO_LINES);
        buf.writeVarInt(p.emeralds);
        writeLines(buf, p.wants, MAX_WANT_LINES);
        writeRoute(buf, p.route);
        buf.writeBoolean(p.byTrain);
        buf.writeUUID(p.train);
        buf.writeBoolean(p.autoRoute);
    }

    private static DiplomacySendPayload read(RegistryFriendlyByteBuf buf) {
        return new DiplomacySendPayload(buf.readBoolean(), buf.readUUID(),
                readIds(buf, MAX_VILLAGERS), readIds(buf, MAX_ANIMALS),
                readLines(buf, MAX_CARGO_LINES), buf.readVarInt(), readLines(buf, MAX_WANT_LINES), readRoute(buf),
                buf.readBoolean(), buf.readUUID(), buf.readBoolean());
    }

    static void writeRoute(FriendlyByteBuf buf, List<BlockPos> route) {
        int points = Math.min(MAX_ROUTE_POINTS, route.size());
        buf.writeVarInt(points);
        for (int i = 0; i < points; i++) buf.writeBlockPos(route.get(i));
    }

    static List<BlockPos> readRoute(FriendlyByteBuf buf) {
        int size = Math.min(MAX_ROUTE_POINTS, buf.readVarInt());
        List<BlockPos> out = new ArrayList<>();
        for (int i = 0; i < size; i++) out.add(buf.readBlockPos());
        return out;
    }

    private static void writeIds(RegistryFriendlyByteBuf buf, List<UUID> ids, int max) {
        int size = Math.min(max, ids.size());
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) buf.writeUUID(ids.get(i));
    }

    private static List<UUID> readIds(RegistryFriendlyByteBuf buf, int max) {
        int size = Math.min(max, buf.readVarInt());
        List<UUID> out = new ArrayList<>();
        for (int i = 0; i < size; i++) out.add(buf.readUUID());
        return out;
    }

    private static void writeLines(RegistryFriendlyByteBuf buf, List<StockLine> lines, int max) {
        int size = Math.min(max, lines.size());
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, lines.get(i).stack().copyWithCount(1));
            buf.writeVarInt(lines.get(i).count());
        }
    }

    private static List<StockLine> readLines(RegistryFriendlyByteBuf buf, int max) {
        int size = Math.min(max, buf.readVarInt());
        List<StockLine> out = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            out.add(new StockLine(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readVarInt()));
        }
        return out;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(DiplomacySendPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player
                    && player.containerMenu instanceof DiplomacyMenu menu
                    && menu.stillValid(player)) {
                DiplomacyService.send(player, menu, payload);
            }
        });
    }
}
