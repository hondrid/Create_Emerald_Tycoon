package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.menu.VillageDataHolder;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;

/** Server -> client: the village summary line shown above every Management tab and in the villager menu. */
public record ManagementSyncPayload(
        boolean linked,
        String villageName,
        String moodName,
        float comfort,
        int villagerCount,
        int bedCount,
        long fragments,
        boolean exportsBlocked,
        String status
) implements CustomPacketPayload {

    public static final Type<ManagementSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "management_sync"));

    public static final StreamCodec<FriendlyByteBuf, ManagementSyncPayload> STREAM_CODEC =
            StreamCodec.of(ManagementSyncPayload::write, ManagementSyncPayload::read);

    public static ManagementSyncPayload create(@Nullable VillageEconomy economy, String status) {
        if (economy == null) {
            return new ManagementSyncPayload(false, "No linked village", "NORMAL", 1.0f, 0, 0, 0L, false, status);
        }
        return new ManagementSyncPayload(
                true,
                "Village #" + economy.getVillageId().toString().substring(0, 8),
                economy.getMoodState().name(),
                economy.getComfortMultiplier(),
                economy.getVillagerCount(),
                economy.getBedCount(),
                economy.getEmeraldFragments(),
                economy.areExportsBlocked(),
                status
        );
    }

    private static void write(FriendlyByteBuf buf, ManagementSyncPayload p) {
        buf.writeBoolean(p.linked);
        buf.writeUtf(p.villageName);
        buf.writeUtf(p.moodName);
        buf.writeFloat(p.comfort);
        buf.writeVarInt(p.villagerCount);
        buf.writeVarInt(p.bedCount);
        buf.writeLong(p.fragments);
        buf.writeBoolean(p.exportsBlocked);
        buf.writeUtf(p.status != null ? p.status : "");
    }

    private static ManagementSyncPayload read(FriendlyByteBuf buf) {
        return new ManagementSyncPayload(
                buf.readBoolean(), buf.readUtf(), buf.readUtf(), buf.readFloat(),
                buf.readVarInt(), buf.readVarInt(), buf.readLong(), buf.readBoolean(), buf.readUtf());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(ManagementSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof VillageDataHolder menu) {
                menu.applyClientSync(payload);
            }
        });
    }
}
