package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.VillagerProfiler;
import com.create.EmeraldTycoon.economy.VillagerProfiler.LogLine;
import com.create.EmeraldTycoon.economy.VillagerProfiler.Profile;
import com.create.EmeraldTycoon.economy.VillagerProfiler.Thought;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;

/** Server -> client: one villager's thoughts, comfort and diary (the "Chronicle" tab). */
public record VillagerProfilePayload(Profile profile) implements CustomPacketPayload {

    public static final Type<VillagerProfilePayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "villager_profile"));

    public static final StreamCodec<FriendlyByteBuf, VillagerProfilePayload> STREAM_CODEC =
            StreamCodec.of(VillagerProfilePayload::write, VillagerProfilePayload::read);

    private static void write(FriendlyByteBuf buf, VillagerProfilePayload payload) {
        Profile p = payload.profile;
        buf.writeUUID(p.id());
        buf.writeUtf(p.name());
        buf.writeResourceLocation(p.professionId());
        buf.writeVarInt(p.level());
        buf.writeVarInt(p.xp());
        buf.writeFloat(p.comfort());
        buf.writeUtf(p.moodLabel());

        List<Thought> thoughts = p.thoughts().size() > VillagerProfiler.MAX_THOUGHTS
                ? p.thoughts().subList(0, VillagerProfiler.MAX_THOUGHTS) : p.thoughts();
        buf.writeVarInt(thoughts.size());
        for (Thought t : thoughts) {
            buf.writeUtf(t.text());
            buf.writeFloat(t.delta());
        }

        List<LogLine> log = p.log().size() > VillagerProfiler.MAX_LOG
                ? p.log().subList(0, VillagerProfiler.MAX_LOG) : p.log();
        buf.writeVarInt(log.size());
        for (LogLine line : log) {
            buf.writeVarInt(line.day());
            buf.writeUtf(line.text());
        }
    }

    private static VillagerProfilePayload read(FriendlyByteBuf buf) {
        var id = buf.readUUID();
        String name = buf.readUtf();
        ResourceLocation profession = buf.readResourceLocation();
        int level = buf.readVarInt();
        int xp = buf.readVarInt();
        float comfort = buf.readFloat();
        String mood = buf.readUtf();

        int thoughtCount = Math.min(VillagerProfiler.MAX_THOUGHTS, Math.max(0, buf.readVarInt()));
        List<Thought> thoughts = new ArrayList<>(thoughtCount);
        for (int i = 0; i < thoughtCount; i++) {
            thoughts.add(new Thought(buf.readUtf(), buf.readFloat()));
        }

        int logCount = Math.min(VillagerProfiler.MAX_LOG, Math.max(0, buf.readVarInt()));
        List<LogLine> log = new ArrayList<>(logCount);
        for (int i = 0; i < logCount; i++) {
            log.add(new LogLine(buf.readVarInt(), buf.readUtf()));
        }
        return new VillagerProfilePayload(new Profile(id, name, profession, level, xp, comfort, mood, thoughts, log));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(VillagerProfilePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof ManagementMenu menu) {
                menu.setProfile(payload.profile);
            }
        });
    }
}
