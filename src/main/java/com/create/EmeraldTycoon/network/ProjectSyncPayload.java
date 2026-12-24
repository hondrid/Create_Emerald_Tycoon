package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.menu.ProjectMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Server -> client: everything the Project Block screen shows. */
public record ProjectSyncPayload(int containerId, String header, String message,
                                 List<ProjectView> projects, List<VillagerView> villagers)
        implements CustomPacketPayload {

    public record ProjectView(UUID id, String name, int placed, int total, int obstructed, boolean complete,
                              List<MaterialView> materials) {}

    public record MaterialView(ResourceLocation item, int need, int have) {}

    /** {@code assigned}: 0 usual job, 1 builds here, 2 builds for another Project Block. */
    public record VillagerView(UUID id, String name, ResourceLocation profession, int assigned) {}

    public static final Type<ProjectSyncPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "project_sync"));

    public static final StreamCodec<FriendlyByteBuf, ProjectSyncPayload> STREAM_CODEC =
            StreamCodec.of(ProjectSyncPayload::write, ProjectSyncPayload::read);

    private static void write(FriendlyByteBuf buf, ProjectSyncPayload payload) {
        buf.writeVarInt(payload.containerId);
        buf.writeUtf(payload.header, 256);
        buf.writeUtf(payload.message, 512);
        buf.writeVarInt(payload.projects.size());
        for (ProjectView p : payload.projects) {
            buf.writeUUID(p.id);
            buf.writeUtf(shorten(p.name, 128), 128);
            buf.writeVarInt(p.placed);
            buf.writeVarInt(p.total);
            buf.writeVarInt(p.obstructed);
            buf.writeBoolean(p.complete);
            buf.writeVarInt(p.materials.size());
            for (MaterialView m : p.materials) {
                buf.writeResourceLocation(m.item);
                buf.writeVarInt(m.need);
                buf.writeVarInt(m.have);
            }
        }
        buf.writeVarInt(payload.villagers.size());
        for (VillagerView v : payload.villagers) {
            buf.writeUUID(v.id);
            buf.writeUtf(shorten(v.name, 128), 128);
            buf.writeResourceLocation(v.profession);
            buf.writeVarInt(v.assigned);
        }
    }

    private static ProjectSyncPayload read(FriendlyByteBuf buf) {
        int containerId = buf.readVarInt();
        String header = buf.readUtf(256);
        String message = buf.readUtf(512);
        int projectCount = buf.readVarInt();
        List<ProjectView> projects = new ArrayList<>();
        for (int i = 0; i < projectCount; i++) {
            projects.add(new ProjectView(buf.readUUID(), buf.readUtf(128), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarInt(), buf.readBoolean(), readMaterials(buf)));
        }
        int villagerCount = buf.readVarInt();
        List<VillagerView> villagers = new ArrayList<>();
        for (int i = 0; i < villagerCount; i++) {
            villagers.add(new VillagerView(buf.readUUID(), buf.readUtf(128), buf.readResourceLocation(),
                    buf.readVarInt()));
        }
        return new ProjectSyncPayload(containerId, header, message, projects, villagers);
    }

    private static List<MaterialView> readMaterials(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        List<MaterialView> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(new MaterialView(buf.readResourceLocation(), buf.readVarInt(), buf.readVarInt()));
        }
        return out;
    }

    private static String shorten(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 3) + "...";
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(ProjectSyncPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player().containerMenu instanceof ProjectMenu menu && menu.containerId == payload.containerId) {
                menu.accept(payload);
            }
        });
    }
}
