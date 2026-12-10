package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.VillagerRoster.OfferInfo;
import com.create.EmeraldTycoon.economy.VillagerRoster.VillagerInfo;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;

/**
 * Server -> client: every villager near the market plus their trades. Uses RegistryFriendlyByteBuf so
 * ItemStacks (including components such as enchanted-book contents) travel intact.
 */
public record VillagerListPayload(BlockPos marketPos, List<VillagerInfo> villagers) implements CustomPacketPayload {

    public static final int MAX_VILLAGERS = 64;
    public static final int MAX_OFFERS = 16;

    public static final Type<VillagerListPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "villager_list"));

    public static final StreamCodec<RegistryFriendlyByteBuf, VillagerListPayload> STREAM_CODEC =
            StreamCodec.of(VillagerListPayload::write, VillagerListPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, VillagerListPayload payload) {
        buf.writeBlockPos(payload.marketPos);

        List<VillagerInfo> villagers = payload.villagers.size() > MAX_VILLAGERS
                ? payload.villagers.subList(0, MAX_VILLAGERS)
                : payload.villagers;
        buf.writeVarInt(villagers.size());

        for (VillagerInfo v : villagers) {
            buf.writeUUID(v.id());
            buf.writeUtf(v.name());
            buf.writeResourceLocation(v.professionId());
            buf.writeVarInt(v.level());
            buf.writeVarInt(v.xp());

            List<OfferInfo> offers = v.offers().size() > MAX_OFFERS ? v.offers().subList(0, MAX_OFFERS) : v.offers();
            buf.writeVarInt(offers.size());
            for (OfferInfo o : offers) {
                buf.writeVarInt(o.index());
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, o.costA());
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, o.costB());
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, o.result());
                buf.writeVarInt(o.uses());
                buf.writeVarInt(o.maxUses());
                buf.writeVarInt(o.xp());
                buf.writeBoolean(o.outOfStock());
            }
        }
    }

    private static VillagerListPayload read(RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();

        int villagerCount = Math.min(MAX_VILLAGERS, Math.max(0, buf.readVarInt()));
        List<VillagerInfo> villagers = new ArrayList<>(villagerCount);
        for (int i = 0; i < villagerCount; i++) {
            var id = buf.readUUID();
            String name = buf.readUtf();
            ResourceLocation profession = buf.readResourceLocation();
            int level = buf.readVarInt();
            int xp = buf.readVarInt();

            int offerCount = Math.min(MAX_OFFERS, Math.max(0, buf.readVarInt()));
            List<OfferInfo> offers = new ArrayList<>(offerCount);
            for (int j = 0; j < offerCount; j++) {
                int index = buf.readVarInt();
                ItemStack costA = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
                ItemStack costB = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
                ItemStack result = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
                int uses = buf.readVarInt();
                int maxUses = buf.readVarInt();
                int offerXp = buf.readVarInt();
                boolean outOfStock = buf.readBoolean();
                offers.add(new OfferInfo(index, costA, costB, result, uses, maxUses, offerXp, outOfStock));
            }
            villagers.add(new VillagerInfo(id, name, profession, level, xp, offers));
        }
        return new VillagerListPayload(pos, villagers);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(VillagerListPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null
                    && context.player().containerMenu instanceof GeneralMarketMenu menu
                    && menu.getMarketPos().equals(payload.marketPos)) {
                menu.setRoster(payload.villagers);
            }
        });
    }
}
