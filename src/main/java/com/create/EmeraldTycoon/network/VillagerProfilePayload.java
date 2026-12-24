package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.VillagerProfiler;
import com.create.EmeraldTycoon.economy.VillagerProfiler.Category;
import com.create.EmeraldTycoon.economy.VillagerProfiler.LogLine;
import com.create.EmeraldTycoon.economy.VillagerProfiler.Need;
import com.create.EmeraldTycoon.economy.VillagerProfiler.Profile;
import com.create.EmeraldTycoon.economy.VillagerProfiler.Thought;
import com.create.EmeraldTycoon.menu.VillageDataHolder;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;

/** Server -> client: one villager's thoughts, comfort, needs and diary (the Chronicle tab and the villager menu). */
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
        buf.writeVarInt(p.xpFloor());
        buf.writeVarInt(p.xpNext() + 1);     // -1 at the top level; shifted so it travels as a small positive number
        buf.writeFloat(p.comfort());
        buf.writeUtf(p.moodLabel());
        buf.writeUtf(p.job());
        buf.writeFloat(p.litterBelow());

        List<Thought> thoughts = p.thoughts().size() > VillagerProfiler.MAX_THOUGHTS
                ? p.thoughts().subList(0, VillagerProfiler.MAX_THOUGHTS) : p.thoughts();
        buf.writeVarInt(thoughts.size());
        for (Thought t : thoughts) {
            buf.writeEnum(t.category());
            buf.writeUtf(t.text());
            buf.writeFloat(t.delta());
        }

        List<Need> needs = p.needs().size() > VillagerProfiler.MAX_NEEDS
                ? p.needs().subList(0, VillagerProfiler.MAX_NEEDS) : p.needs();
        buf.writeVarInt(needs.size());
        for (Need n : needs) {
            buf.writeResourceLocation(n.item());
            buf.writeVarInt(n.amount());
            buf.writeVarInt(n.stock());
            buf.writeBoolean(n.food());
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
        int xpFloor = buf.readVarInt();
        int xpNext = buf.readVarInt() - 1;
        float comfort = buf.readFloat();
        String mood = buf.readUtf();
        String job = buf.readUtf();
        float litterBelow = buf.readFloat();

        int thoughtCount = Math.min(VillagerProfiler.MAX_THOUGHTS, Math.max(0, buf.readVarInt()));
        List<Thought> thoughts = new ArrayList<>(thoughtCount);
        for (int i = 0; i < thoughtCount; i++) {
            thoughts.add(new Thought(buf.readEnum(Category.class), buf.readUtf(), buf.readFloat()));
        }

        int needCount = Math.min(VillagerProfiler.MAX_NEEDS, Math.max(0, buf.readVarInt()));
        List<Need> needs = new ArrayList<>(needCount);
        for (int i = 0; i < needCount; i++) {
            needs.add(new Need(buf.readResourceLocation(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean()));
        }

        int logCount = Math.min(VillagerProfiler.MAX_LOG, Math.max(0, buf.readVarInt()));
        List<LogLine> log = new ArrayList<>(logCount);
        for (int i = 0; i < logCount; i++) {
            log.add(new LogLine(buf.readVarInt(), buf.readUtf()));
        }
        return new VillagerProfilePayload(new Profile(id, name, profession, level, xp, xpFloor, xpNext, comfort, mood, job,
                litterBelow, thoughts, needs, log));
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(VillagerProfilePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof VillageDataHolder menu) {
                menu.setProfile(payload.profile);
            }
        });
    }
}
