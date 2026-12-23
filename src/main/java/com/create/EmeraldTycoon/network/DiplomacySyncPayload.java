package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

/** Server -> client: everything the Diplomacy screen shows. */
public record DiplomacySyncPayload(
        String villageName,
        long bank,
        int minCaravanVillagers,
        List<Destination> destinations,
        List<Candidate> villagers,
        List<Animal> animals,
        List<StockLine> stock,
        UUID shopVillage,
        List<StockLine> shopStock,
        List<TripLine> trips,
        List<String> reports,
        String status,
        boolean departed,
        BlockPos homeStop,
        boolean homeInn,
        int blocksPerDay,
        List<Waypoint> waypoints,
        boolean trains,
        String homeStation,
        AutoRoute autoRoute
) implements CustomPacketPayload {

    public static final int MAX_ENTRIES = 64;
    public static final int MAX_STOCK = 256;
    private static final int MAX_ROUTE_LINE = 4096;

    public record Destination(UUID villageId, String name, ResourceLocation biome, float comfort, String mood,
                              int villagers, int beds, int animals, int distance, int travelDays,
                              BlockPos stop, boolean inn, List<BlockPos> lastRoute, Rail rail) {}

    /**
     * Travelling there by train. {@code problem} is empty when it is possible. The distance is along the track
     * and the days are one way.
     */
    public record Rail(String from, String to, String problem, List<TrainOption> trains, int distance,
                       int travelDays) {}

    public record TrainOption(UUID id, String name, int seats, int free) {}

    public record Waypoint(BlockPos pos, String name) {}

    /** The automatic route to a village past the given waypoints. Not {@code ready} while it is worked out. */
    public record AutoRoute(UUID village, List<BlockPos> stops, boolean ready, int length, int water,
                            int road, List<BlockPos> points) {
        public static final AutoRoute NONE =
                new AutoRoute(DiplomacyActionPayload.NONE, List.of(), false, 0, 0, 0, List.of());
    }

    public record Candidate(UUID id, String name, ResourceLocation profession, int level) {}

    /** {@code problem} is empty when the animal can be taken. */
    public record Animal(UUID id, String name, boolean chest, int distance, String problem) {}

    public record StockLine(ItemStack stack, int count) {}

    public record TripLine(UUID id, boolean caravan, String destination, String stage, int day, int totalDays,
                           int villagers, int animals, boolean cancellable, String where) {}

    public static final Type<DiplomacySyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "diplomacy_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, DiplomacySyncPayload> STREAM_CODEC =
            StreamCodec.of(DiplomacySyncPayload::write, DiplomacySyncPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, DiplomacySyncPayload p) {
        buf.writeUtf(p.villageName);
        buf.writeLong(p.bank);
        buf.writeVarInt(p.minCaravanVillagers);
        writeList(buf, p.destinations, MAX_ENTRIES, (b, d) -> {
            b.writeUUID(d.villageId());
            b.writeUtf(d.name());
            b.writeResourceLocation(d.biome());
            b.writeFloat(d.comfort());
            b.writeUtf(d.mood());
            b.writeVarInt(d.villagers());
            b.writeVarInt(d.beds());
            b.writeVarInt(d.animals());
            b.writeVarInt(d.distance());
            b.writeVarInt(d.travelDays());
            b.writeBlockPos(d.stop());
            b.writeBoolean(d.inn());
            writeList(b, d.lastRoute(), MAX_ENTRIES, (inner, pos) -> inner.writeBlockPos(pos));
            b.writeUtf(d.rail().from());
            b.writeUtf(d.rail().to());
            b.writeUtf(d.rail().problem());
            writeList(b, d.rail().trains(), MAX_ENTRIES, (inner, t) -> {
                inner.writeUUID(t.id());
                inner.writeUtf(t.name());
                inner.writeVarInt(t.seats());
                inner.writeVarInt(t.free());
            });
            b.writeVarInt(d.rail().distance());
            b.writeVarInt(d.rail().travelDays());
        });
        writeList(buf, p.villagers, MAX_ENTRIES, (b, v) -> {
            b.writeUUID(v.id());
            b.writeUtf(v.name());
            b.writeResourceLocation(v.profession());
            b.writeVarInt(v.level());
        });
        writeList(buf, p.animals, MAX_ENTRIES, (b, a) -> {
            b.writeUUID(a.id());
            b.writeUtf(a.name());
            b.writeBoolean(a.chest());
            b.writeVarInt(a.distance());
            b.writeUtf(a.problem());
        });
        writeList(buf, p.stock, MAX_STOCK, DiplomacySyncPayload::writeStock);
        buf.writeUUID(p.shopVillage);
        writeList(buf, p.shopStock, MAX_STOCK, DiplomacySyncPayload::writeStock);
        writeList(buf, p.trips, MAX_ENTRIES, (b, t) -> {
            b.writeUUID(t.id());
            b.writeBoolean(t.caravan());
            b.writeUtf(t.destination());
            b.writeUtf(t.stage());
            b.writeVarInt(t.day());
            b.writeVarInt(t.totalDays());
            b.writeVarInt(t.villagers());
            b.writeVarInt(t.animals());
            b.writeBoolean(t.cancellable());
            b.writeUtf(t.where());
        });
        writeList(buf, p.reports, MAX_ENTRIES, (b, s) -> b.writeUtf(s));
        buf.writeUtf(p.status);
        buf.writeBoolean(p.departed);
        buf.writeBlockPos(p.homeStop);
        buf.writeBoolean(p.homeInn);
        buf.writeVarInt(p.blocksPerDay);
        writeList(buf, p.waypoints, MAX_ENTRIES, (b, w) -> {
            b.writeBlockPos(w.pos());
            b.writeUtf(w.name());
        });
        buf.writeBoolean(p.trains);
        buf.writeUtf(p.homeStation);
        buf.writeUUID(p.autoRoute.village());
        DiplomacySendPayload.writeRoute(buf, p.autoRoute.stops());
        buf.writeBoolean(p.autoRoute.ready());
        buf.writeVarInt(p.autoRoute.length());
        buf.writeVarInt(p.autoRoute.water());
        buf.writeVarInt(p.autoRoute.road());
        writeList(buf, p.autoRoute.points(), MAX_ROUTE_LINE, (b, pos) -> b.writeBlockPos(pos));
    }

    private static DiplomacySyncPayload read(RegistryFriendlyByteBuf buf) {
        String villageName = buf.readUtf();
        long bank = buf.readLong();
        int minVillagers = buf.readVarInt();
        List<Destination> destinations = readList(buf, b -> new Destination(b.readUUID(), b.readUtf(),
                b.readResourceLocation(), b.readFloat(), b.readUtf(), b.readVarInt(), b.readVarInt(),
                b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readBlockPos(), b.readBoolean(),
                readList(b, inner -> inner.readBlockPos()),
                new Rail(b.readUtf(), b.readUtf(), b.readUtf(), readList(b, inner -> new TrainOption(
                        inner.readUUID(), inner.readUtf(), inner.readVarInt(), inner.readVarInt())),
                        b.readVarInt(), b.readVarInt())));
        List<Candidate> villagers = readList(buf, b -> new Candidate(b.readUUID(), b.readUtf(),
                b.readResourceLocation(), b.readVarInt()));
        List<Animal> animals = readList(buf, b -> new Animal(b.readUUID(), b.readUtf(), b.readBoolean(),
                b.readVarInt(), b.readUtf()));
        List<StockLine> stock = readList(buf, DiplomacySyncPayload::readStock);
        UUID shopVillage = buf.readUUID();
        List<StockLine> shopStock = readList(buf, DiplomacySyncPayload::readStock);
        List<TripLine> trips = readList(buf, b -> new TripLine(b.readUUID(), b.readBoolean(), b.readUtf(),
                b.readUtf(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readVarInt(), b.readBoolean(), b.readUtf()));
        List<String> reports = readList(buf, b -> b.readUtf());
        return new DiplomacySyncPayload(villageName, bank, minVillagers, destinations, villagers, animals, stock,
                shopVillage, shopStock, trips, reports, buf.readUtf(), buf.readBoolean(), buf.readBlockPos(),
                buf.readBoolean(), buf.readVarInt(),
                readList(buf, b -> new Waypoint(b.readBlockPos(), b.readUtf())), buf.readBoolean(), buf.readUtf(),
                new AutoRoute(buf.readUUID(), DiplomacySendPayload.readRoute(buf), buf.readBoolean(),
                        buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), readList(buf, b -> b.readBlockPos())));
    }

    private static void writeStock(RegistryFriendlyByteBuf buf, StockLine line) {
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, line.stack().copyWithCount(1));
        buf.writeVarInt(line.count());
    }

    private static StockLine readStock(RegistryFriendlyByteBuf buf) {
        return new StockLine(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readVarInt());
    }

    private static <T> void writeList(RegistryFriendlyByteBuf buf, List<T> list, int max,
                                      BiConsumer<RegistryFriendlyByteBuf, T> writer) {
        int size = Math.min(max, list.size());
        buf.writeVarInt(size);
        for (int i = 0; i < size; i++) {
            writer.accept(buf, list.get(i));
        }
    }

    private static <T> List<T> readList(RegistryFriendlyByteBuf buf, Function<RegistryFriendlyByteBuf, T> reader) {
        int size = buf.readVarInt();
        List<T> out = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            out.add(reader.apply(buf));
        }
        return out;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(DiplomacySyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof DiplomacyMenu menu) {
                menu.applyClientSync(payload);
            }
        });
    }
}
