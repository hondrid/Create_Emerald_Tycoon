package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.CraftingRequest;
import com.create.EmeraldTycoon.economy.CraftingRequests;
import com.create.EmeraldTycoon.economy.RequestFilter;
import com.create.EmeraldTycoon.economy.RequestLists;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerNames;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server -> client: everything the Requests tab needs besides the recipes (the client already has those):
 * the server's limits and item rules, the village stock (ingredients come from it) and the village's open orders.
 */
public record RequestsPayload(
        boolean enabled,
        RequestFilter.Rules rules,
        int maxCrafts,
        int craftsPerDay,
        int maxQueue,
        List<StockEntry> stock,
        List<RequestInfo> requests
) implements CustomPacketPayload {

    public static final int MAX_RULE_ENTRIES = RequestLists.MAX_ENTRIES;
    public static final int MAX_STOCK = 512;
    public static final int MAX_REQUESTS = 64;

    public record StockEntry(ResourceLocation item, int count) {}

    /**
     * villagerName comes from the server so orders for a villager who has since died still show.
     * waiting: the village stock cannot cover a single craft right now.
     * canCancel: the viewer owns the order or is an operator.
     */
    public record RequestInfo(
            UUID id,
            UUID villagerId,
            String villagerName,
            ResourceLocation item,
            int resultCount,
            int done,
            int total,
            String owner,
            boolean canCancel,
            boolean waiting,
            long feePaid
    ) {}

    public static final Type<RequestsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "requests"));

    public static final StreamCodec<FriendlyByteBuf, RequestsPayload> STREAM_CODEC =
            StreamCodec.of(RequestsPayload::write, RequestsPayload::read);

    public static RequestsPayload build(ServerPlayer player, ServerLevel level, VillageEconomy economy) {
        List<StockEntry> stock = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Integer> e : economy.getAllItemStock().entrySet()) {
            if (stock.size() >= MAX_STOCK) {
                break;
            }
            stock.add(new StockEntry(e.getKey(), e.getValue()));
        }
        List<RequestInfo> requests = new ArrayList<>();
        Map<ResourceLocation, Boolean> waitingByItem = new HashMap<>();   // several orders often share an item
        for (CraftingRequest r : EconomyDatabaseManager.getRequests(economy.getVillageId())) {
            if (requests.size() >= MAX_REQUESTS) {
                break;
            }
            requests.add(new RequestInfo(r.id(), r.villagerId(), VillagerNames.nameFor(r.villagerId()), r.item(),
                    r.resultCount(), r.done(), r.total(), r.ownerName(),
                    r.ownerId().equals(player.getUUID()) || player.hasPermissions(2),
                    waitingByItem.computeIfAbsent(r.item(), item -> CraftingRequests.isWaiting(level, economy, item)),
                    r.feePaid()));
        }
        return new RequestsPayload(
                EmeraldTycoonConfig.REQUESTS_ENABLED.get(),
                RequestFilter.configured(),
                EmeraldTycoonConfig.REQUEST_MAX_CRAFTS.get(),
                EmeraldTycoonConfig.REQUEST_CRAFTS_PER_DAY.get(),
                EmeraldTycoonConfig.REQUEST_MAX_QUEUE.get(),
                stock,
                requests);
    }

    private static void write(FriendlyByteBuf buf, RequestsPayload p) {
        buf.writeBoolean(p.enabled);
        buf.writeBoolean(p.rules.vanillaBlocks());
        writeStrings(buf, p.rules.blacklist());
        writeStrings(buf, p.rules.whitelist());
        buf.writeVarInt(p.maxCrafts);
        buf.writeVarInt(p.craftsPerDay);
        buf.writeVarInt(p.maxQueue);

        List<StockEntry> stock = p.stock.size() > MAX_STOCK ? p.stock.subList(0, MAX_STOCK) : p.stock;
        buf.writeVarInt(stock.size());
        for (StockEntry s : stock) {
            buf.writeResourceLocation(s.item());
            buf.writeVarInt(s.count());
        }

        List<RequestInfo> requests = p.requests.size() > MAX_REQUESTS ? p.requests.subList(0, MAX_REQUESTS) : p.requests;
        buf.writeVarInt(requests.size());
        for (RequestInfo r : requests) {
            buf.writeUUID(r.id());
            buf.writeUUID(r.villagerId());
            buf.writeUtf(r.villagerName());
            buf.writeResourceLocation(r.item());
            buf.writeVarInt(r.resultCount());
            buf.writeVarInt(r.done());
            buf.writeVarInt(r.total());
            buf.writeUtf(r.owner());
            buf.writeBoolean(r.canCancel());
            buf.writeBoolean(r.waiting());
            buf.writeVarLong(r.feePaid());
        }
    }

    private static RequestsPayload read(FriendlyByteBuf buf) {
        boolean enabled = buf.readBoolean();
        boolean vanillaBlocks = buf.readBoolean();
        List<String> blacklist = readStrings(buf);
        List<String> whitelist = readStrings(buf);
        int maxCrafts = buf.readVarInt();
        int craftsPerDay = buf.readVarInt();
        int maxQueue = buf.readVarInt();

        int stockCount = Math.min(MAX_STOCK, Math.max(0, buf.readVarInt()));
        List<StockEntry> stock = new ArrayList<>(stockCount);
        for (int i = 0; i < stockCount; i++) {
            stock.add(new StockEntry(buf.readResourceLocation(), buf.readVarInt()));
        }

        int requestCount = Math.min(MAX_REQUESTS, Math.max(0, buf.readVarInt()));
        List<RequestInfo> requests = new ArrayList<>(requestCount);
        for (int i = 0; i < requestCount; i++) {
            requests.add(new RequestInfo(buf.readUUID(), buf.readUUID(), buf.readUtf(), buf.readResourceLocation(),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(),
                    buf.readBoolean(), buf.readBoolean(), buf.readVarLong()));
        }
        return new RequestsPayload(enabled, new RequestFilter.Rules(blacklist, whitelist, vanillaBlocks),
                maxCrafts, craftsPerDay, maxQueue, stock, requests);
    }

    private static void writeStrings(FriendlyByteBuf buf, List<String> entries) {
        List<String> list = entries.size() > MAX_RULE_ENTRIES ? entries.subList(0, MAX_RULE_ENTRIES) : entries;
        buf.writeVarInt(list.size());
        for (String entry : list) {
            buf.writeUtf(entry, 256);
        }
    }

    private static List<String> readStrings(FriendlyByteBuf buf) {
        int count = Math.min(MAX_RULE_ENTRIES, Math.max(0, buf.readVarInt()));
        List<String> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            list.add(buf.readUtf(256));
        }
        return list;
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(RequestsPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof ManagementMenu menu) {
                menu.setRequests(payload);
            }
        });
    }
}
