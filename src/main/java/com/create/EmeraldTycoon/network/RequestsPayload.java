package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.SpecialOffers;
import com.create.EmeraldTycoon.economy.SpecialOrder;
import com.create.EmeraldTycoon.economy.SpecialOrders;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerNames;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.economy.VillagerWishes;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.menu.VillagerMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server -> client, for the Requests tab of the villager menu: what the villager wishes for, what their profession
 * can make as a special order (with fees and the ingredients' stock), and the village's open orders.
 * Uses RegistryFriendlyByteBuf so the finished items travel with their enchantments.
 */
public record RequestsPayload(
        List<VillagerRequests> villagers,
        List<ProfessionOffers> professions,
        List<OrderInfo> orders
) implements CustomPacketPayload {

    public static final int MAX_VILLAGERS = 64;
    public static final int MAX_PROFESSIONS = 16;
    public static final int MAX_OFFERS = 16;
    public static final int MAX_INPUTS = SpecialOffers.MAX_INPUTS;
    public static final int MAX_ORDERS = 64;

    /** stock is what the village holds. In an order's missing list, amount is how many are still short. */
    public record InputInfo(ResourceLocation item, int amount, int stock) {}

    public record OfferInfo(String key, ItemStack result, int tier, int days, long fee, List<InputInfo> inputs) {}

    public record ProfessionOffers(ResourceLocation profession, List<OfferInfo> offers) {}

    public record WishInfo(ResourceLocation item, int amount, int daysLeft) {}

    /** delightDays is 0 when the villager is not delighted. */
    public record VillagerRequests(UUID id, @Nullable WishInfo wish, int delightDays) {}

    /** daysLeft is -1 while the order waits for its ingredients; missing lists what the stock still lacks. */
    public record OrderInfo(
            UUID id,
            UUID villagerId,
            String villagerName,
            ItemStack result,
            String ownerName,
            int daysLeft,
            int daysTotal,
            long fee,
            List<InputInfo> missing
    ) {}

    public static final Type<RequestsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "requests"));

    public static final StreamCodec<RegistryFriendlyByteBuf, RequestsPayload> STREAM_CODEC =
            StreamCodec.of(RequestsPayload::write, RequestsPayload::read);

    /**
     * What the villager menu needs for one villager: their wish, their profession's special items and the
     * village's open orders for them. Orders of villagers who are no longer around are included too, so that they
     * can still be cancelled from any villager's menu.
     */
    public static RequestsPayload build(ServerPlayer player, ServerLevel level, BlockPos market, VillageEconomy economy,
                                        UUID focus) {
        int today = VillagerWishes.today(level);
        List<VillagerRequests> villagers = new ArrayList<>();
        Map<ResourceLocation, List<OfferInfo>> professions = new LinkedHashMap<>();
        Set<UUID> present = new HashSet<>();

        for (Villager villager : VillagerRoster.nearby(level, market)) {
            present.add(villager.getUUID());
            if (!villager.getUUID().equals(focus)) {
                continue;
            }
            VillagerWishes.Wish wish = VillagerWishes.current(villager, today);
            int delight = VillagerWishes.delightDaysLeft(villager, today);
            boolean hasOffers = !SpecialOffers.offersFor(villager).isEmpty();
            ResourceLocation profession =
                    BuiltInRegistries.VILLAGER_PROFESSION.getKey(villager.getVillagerData().getProfession());
            if (hasOffers) {
                professions.put(profession, offersOf(level, economy, SpecialOffers.offersFor(villager)));
            }
            villagers.add(new VillagerRequests(villager.getUUID(),
                    wish == null ? null : new WishInfo(wish.item(), wish.amount(), wish.daysLeft(today)),
                    delight));
        }

        List<ProfessionOffers> offers = new ArrayList<>();
        professions.forEach((id, list) -> offers.add(new ProfessionOffers(id, list)));

        List<OrderInfo> orders = new ArrayList<>();
        for (SpecialOrder order : EconomyDatabaseManager.getSpecialOrders(economy.getVillageId())) {
            if (orders.size() >= MAX_ORDERS) {
                break;
            }
            if (!order.villagerId().equals(focus) && present.contains(order.villagerId())) {
                continue;   // another villager's order; it shows in that villager's menu
            }
            ItemStack result = ItemData.decode(order.resultData(), level.registryAccess());
            if (result.isEmpty()) {
                continue;
            }
            List<InputInfo> missing = new ArrayList<>();
            if (!order.started()) {
                SpecialOrders.missing(economy, order).forEach((id, lacking) -> {
                    if (missing.size() < MAX_INPUTS) {
                        missing.add(new InputInfo(id, lacking, economy.getItemStock(id)));
                    }
                });
            }
            orders.add(new OrderInfo(order.id(), order.villagerId(), VillagerNames.nameFor(order.villagerId()),
                    result, order.ownerName(), order.daysLeft(), order.daysTotal(), order.feePaid(), missing));
        }
        return new RequestsPayload(villagers, offers, orders);
    }

    private static List<OfferInfo> offersOf(ServerLevel level, VillageEconomy economy, List<SpecialOffers.Offer> offers) {
        List<OfferInfo> out = new ArrayList<>();
        for (SpecialOffers.Offer offer : offers) {
            if (out.size() >= MAX_OFFERS) {
                break;
            }
            ItemStack result = offer.result(level.registryAccess());
            if (result.isEmpty() || offer.key().length() > 500) {
                continue;   // an enchantment this server doesn't know, or a key too long to send
            }
            List<InputInfo> inputs = new ArrayList<>();
            for (SpecialOffers.Input input : offer.inputs()) {
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(input.item());
                inputs.add(new InputInfo(id, input.amount(), economy.getItemStock(id)));
            }
            out.add(new OfferInfo(offer.key(), result, offer.tier(), offer.days(), SpecialOrders.fee(result), inputs));
        }
        return out;
    }

    // ------------------------------------------------------------------ wire format

    private static void write(RegistryFriendlyByteBuf buf, RequestsPayload p) {
        buf.writeVarInt(p.villagers.size());
        for (VillagerRequests v : p.villagers) {
            buf.writeUUID(v.id());
            buf.writeBoolean(v.wish() != null);
            if (v.wish() != null) {
                buf.writeResourceLocation(v.wish().item());
                buf.writeVarInt(v.wish().amount());
                buf.writeVarInt(v.wish().daysLeft());
            }
            buf.writeVarInt(v.delightDays());
        }
        buf.writeVarInt(p.professions.size());
        for (ProfessionOffers prof : p.professions) {
            buf.writeResourceLocation(prof.profession());
            buf.writeVarInt(prof.offers().size());
            for (OfferInfo o : prof.offers()) {
                buf.writeUtf(o.key(), 512);
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, o.result());
                buf.writeVarInt(o.tier());
                buf.writeVarInt(o.days());
                buf.writeVarLong(o.fee());
                writeInputs(buf, o.inputs());
            }
        }
        buf.writeVarInt(p.orders.size());
        for (OrderInfo o : p.orders) {
            buf.writeUUID(o.id());
            buf.writeUUID(o.villagerId());
            buf.writeUtf(o.villagerName(), 64);
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, o.result());
            buf.writeUtf(o.ownerName(), 64);
            buf.writeVarInt(o.daysLeft() + 1);   // -1 (waiting) is sent as 0
            buf.writeVarInt(o.daysTotal());
            buf.writeVarLong(o.fee());
            writeInputs(buf, o.missing());
        }
    }

    private static void writeInputs(RegistryFriendlyByteBuf buf, List<InputInfo> inputs) {
        int count = Math.min(MAX_INPUTS, inputs.size());
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            InputInfo in = inputs.get(i);
            buf.writeResourceLocation(in.item());
            buf.writeVarInt(in.amount());
            buf.writeVarInt(in.stock());
        }
    }

    private static List<InputInfo> readInputs(RegistryFriendlyByteBuf buf) {
        int count = Math.min(MAX_INPUTS, Math.max(0, buf.readVarInt()));
        List<InputInfo> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(new InputInfo(buf.readResourceLocation(), buf.readVarInt(), buf.readVarInt()));
        }
        return out;
    }

    private static RequestsPayload read(RegistryFriendlyByteBuf buf) {
        int villagerCount = Math.min(MAX_VILLAGERS, Math.max(0, buf.readVarInt()));
        List<VillagerRequests> villagers = new ArrayList<>(villagerCount);
        for (int i = 0; i < villagerCount; i++) {
            UUID id = buf.readUUID();
            WishInfo wish = null;
            if (buf.readBoolean()) {
                wish = new WishInfo(buf.readResourceLocation(), buf.readVarInt(), buf.readVarInt());
            }
            villagers.add(new VillagerRequests(id, wish, buf.readVarInt()));
        }
        int professionCount = Math.min(MAX_PROFESSIONS, Math.max(0, buf.readVarInt()));
        List<ProfessionOffers> professions = new ArrayList<>(professionCount);
        for (int i = 0; i < professionCount; i++) {
            ResourceLocation profession = buf.readResourceLocation();
            int offerCount = Math.min(MAX_OFFERS, Math.max(0, buf.readVarInt()));
            List<OfferInfo> offers = new ArrayList<>(offerCount);
            for (int j = 0; j < offerCount; j++) {
                offers.add(new OfferInfo(buf.readUtf(512), ItemStack.OPTIONAL_STREAM_CODEC.decode(buf),
                        buf.readVarInt(), buf.readVarInt(), buf.readVarLong(), readInputs(buf)));
            }
            professions.add(new ProfessionOffers(profession, offers));
        }
        int orderCount = Math.min(MAX_ORDERS, Math.max(0, buf.readVarInt()));
        List<OrderInfo> orders = new ArrayList<>(orderCount);
        for (int i = 0; i < orderCount; i++) {
            orders.add(new OrderInfo(buf.readUUID(), buf.readUUID(), buf.readUtf(64),
                    ItemStack.OPTIONAL_STREAM_CODEC.decode(buf), buf.readUtf(64),
                    buf.readVarInt() - 1, buf.readVarInt(), buf.readVarLong(), readInputs(buf)));
        }
        return new RequestsPayload(villagers, professions, orders);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(RequestsPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof VillagerMenu menu) {
                menu.setRequests(payload);
            }
        });
    }
}
