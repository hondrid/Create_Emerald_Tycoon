package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.economy.JobPlanner;
import com.create.EmeraldTycoon.economy.ProfessionTables;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import com.create.EmeraldTycoon.project.BuilderJobs;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Client -> server: choose what a villager produces each day.
 * An empty item means "back to a random pick" and emeraldtycoon:idle means "rest, no job". With applyToProfession the choice is copied to every
 * villager of the same profession in the village (each one still has to have the tier unlocked).
 */
public record SetJobPayload(UUID villagerId, String item, boolean applyToProfession) implements CustomPacketPayload {

    public static final Type<SetJobPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "set_job"));

    public static final StreamCodec<FriendlyByteBuf, SetJobPayload> STREAM_CODEC =
            StreamCodec.of(SetJobPayload::write, SetJobPayload::read);

    private static void write(FriendlyByteBuf buf, SetJobPayload payload) {
        buf.writeUUID(payload.villagerId);
        buf.writeUtf(payload.item, 256);
        buf.writeBoolean(payload.applyToProfession);
    }

    private static SetJobPayload read(FriendlyByteBuf buf) {
        return new SetJobPayload(buf.readUUID(), buf.readUtf(256), buf.readBoolean());
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleServer(SetJobPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)
                    || !(player.containerMenu instanceof ManagementMenu menu)
                    || !menu.stillValid(player)) {
                return;
            }
            ServerLevel level = player.serverLevel();
            BlockPos market = menu.getMarketPos();
            if (!level.isLoaded(market) || !(level.getBlockEntity(market) instanceof GeneralMarketBlockEntity marketBE)) {
                return;
            }
            VillageEconomy economy = marketBE.syncAndGetEconomy(level);
            if (economy == null) {
                return;
            }
            Villager target = VillagerRoster.find(level, market, payload.villagerId);
            if (target == null) {
                menu.syncToPlayer(player, economy, level, "That villager isn't nearby any more.");
                return;
            }

            ResourceLocation item = null;
            if (!payload.item.isEmpty()) {
                item = ResourceLocation.tryParse(payload.item);
                if (item == null) {
                    return;
                }
            }

            List<Villager> targets = new ArrayList<>();
            if (payload.applyToProfession) {
                for (Villager v : VillagerRoster.nearby(level, market)) {
                    if (v.getVillagerData().getProfession() == target.getVillagerData().getProfession()
                            && (v == target || !BuilderJobs.isBuilder(economy.getJobAssignment(v.getUUID())))) {
                        targets.add(v);
                    }
                }
            } else {
                targets.add(target);
            }

            int changed = 0;
            for (Villager v : targets) {
                if (item != null && !canDo(v, item)) {
                    continue;
                }
                economy.setJobAssignment(v.getUUID(), item);
                changed++;
            }

            String status;
            if (changed == 0) {
                status = JobPlanner.IDLE.equals(item) ? "That villager has no job to pause." : "That item isn't unlocked yet.";
            } else if (JobPlanner.IDLE.equals(item)) {
                status = changed + (changed == 1 ? " villager" : " villagers") + " will rest and only use their daily needs.";
            } else if (item == null) {
                status = "Back to a random pick for " + changed + (changed == 1 ? " villager." : " villagers.");
            } else {
                status = changed + (changed == 1 ? " villager" : " villagers") + " will now make "
                        + BuiltInRegistries.ITEM.get(item).getDescription().getString() + ".";
            }
            menu.syncToPlayer(player, economy, level, status);
        });
    }

    /** Idle needs a job to pause; anything else has to be an unlocked product. */
    private static boolean canDo(Villager villager, ResourceLocation item) {
        if (JobPlanner.IDLE.equals(item)) {
            return !ProfessionTables.producedBy(villager).isEmpty();
        }
        for (ProfessionTables.Entry entry : ProfessionTables.producedBy(villager)) {
            if (BuiltInRegistries.ITEM.getKey(entry.item()).equals(item)) {
                return true;
            }
        }
        return false;
    }
}
