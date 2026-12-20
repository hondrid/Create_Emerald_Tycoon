package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.PriceCatalog;
import com.create.EmeraldTycoon.economy.ProfessionTables;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.menu.ManagementMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.Villager;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server -> client: what each working villager can produce and what they are set to produce.
 * Options include tiers the villager has not reached yet so the screen can show them locked.
 * Each villager also carries their daily upkeep (what they consume) and how well it is covered.
 */
public record JobsPayload(List<VillagerJobs> villagers) implements CustomPacketPayload {

    public static final int MAX_VILLAGERS = 64;
    public static final int MAX_OPTIONS = 16;
    public static final int MAX_NEEDS = 16;

    /** yieldPerDay uses the same formula as the daily simulation (amount x comfort / biome scarcity). */
    public record JobOption(ResourceLocation item, int tier, float yieldPerDay, int stock) {}

    /**
     * One thing the villager uses up every day (their profession's needs plus the shared "common" needs).
     * fill is how much of it the village stock covers today (1.0 = fully covered).
     */
    public record NeedInfo(ResourceLocation item, float amountPerDay, int stock, float fill) {}

    /** supply is the amount-weighted average of the needs' fill; production chance, wages and XP scale with it. */
    public record VillagerJobs(
            UUID id,
            @Nullable ResourceLocation assigned,
            List<JobOption> options,
            float supply,
            List<NeedInfo> needs
    ) {}

    public static final Type<JobsPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "villager_jobs"));

    public static final StreamCodec<FriendlyByteBuf, JobsPayload> STREAM_CODEC =
            StreamCodec.of(JobsPayload::write, JobsPayload::read);

    public static JobsPayload build(ServerLevel level, BlockPos market, VillageEconomy economy) {
        MarketCategory.BiomeMultipliers biome = BiomePriceManager.resolve(level.getBiome(market));
        List<VillagerJobs> out = new ArrayList<>();
        for (Villager villager : VillagerRoster.nearby(level, market)) {
            if (out.size() >= MAX_VILLAGERS) {
                break;
            }
            List<ProfessionTables.Entry> all = ProfessionTables.allProducedBy(villager);
            if (all.isEmpty()) {
                continue;   // unemployed and nitwits have nothing to choose
            }
            int reached = villager.getVillagerData().getLevel();
            ResourceLocation assigned = economy.getJobAssignment(villager.getUUID());
            ResourceLocation active = null;
            List<JobOption> options = new ArrayList<>();
            for (ProfessionTables.Entry entry : all) {
                if (options.size() >= MAX_OPTIONS) {
                    break;
                }
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(entry.item());
                float scarcity = biome.forCategory(PriceCatalog.resolve(entry.item()).category());
                float yield = (float) (entry.amount() * economy.getComfortMultiplier() / scarcity);
                options.add(new JobOption(id, entry.tier(), yield, economy.getItemStock(id)));
                if (entry.tier() <= reached && id.equals(assigned)) {
                    active = id;
                }
            }
            options.sort(Comparator.comparingInt(JobOption::tier));

            // Daily upkeep: merge duplicate items, then work out how well the village stock covers each one
            Map<ResourceLocation, Double> upkeep = new LinkedHashMap<>();
            for (ProfessionTables.Entry need : ProfessionTables.consumedBy(villager)) {
                upkeep.merge(BuiltInRegistries.ITEM.getKey(need.item()), need.amount(), Double::sum);
            }
            List<NeedInfo> needs = new ArrayList<>();
            double weight = 0.0;
            double met = 0.0;
            for (Map.Entry<ResourceLocation, Double> need : upkeep.entrySet()) {
                int stock = economy.getItemStock(need.getKey());
                double amount = need.getValue();
                double fill = Math.min(1.0, stock / Math.max(1.0, Math.ceil(amount)));
                weight += amount;
                met += amount * fill;
                if (needs.size() < MAX_NEEDS) {
                    needs.add(new NeedInfo(need.getKey(), (float) amount, stock, (float) fill));
                }
            }
            float supply = weight > 0.0 ? (float) (met / weight) : 1.0f;
            out.add(new VillagerJobs(villager.getUUID(), active, options, supply, needs));
        }
        return new JobsPayload(out);
    }

    private static void write(FriendlyByteBuf buf, JobsPayload payload) {
        List<VillagerJobs> list = payload.villagers.size() > MAX_VILLAGERS
                ? payload.villagers.subList(0, MAX_VILLAGERS) : payload.villagers;
        buf.writeVarInt(list.size());
        for (VillagerJobs v : list) {
            buf.writeUUID(v.id());
            buf.writeBoolean(v.assigned() != null);
            if (v.assigned() != null) {
                buf.writeResourceLocation(v.assigned());
            }
            List<JobOption> options = v.options().size() > MAX_OPTIONS
                    ? v.options().subList(0, MAX_OPTIONS) : v.options();
            buf.writeVarInt(options.size());
            for (JobOption o : options) {
                buf.writeResourceLocation(o.item());
                buf.writeVarInt(o.tier());
                buf.writeFloat(o.yieldPerDay());
                buf.writeVarInt(o.stock());
            }
            buf.writeFloat(v.supply());
            List<NeedInfo> needs = v.needs().size() > MAX_NEEDS ? v.needs().subList(0, MAX_NEEDS) : v.needs();
            buf.writeVarInt(needs.size());
            for (NeedInfo n : needs) {
                buf.writeResourceLocation(n.item());
                buf.writeFloat(n.amountPerDay());
                buf.writeVarInt(n.stock());
                buf.writeFloat(n.fill());
            }
        }
    }

    private static JobsPayload read(FriendlyByteBuf buf) {
        int count = Math.min(MAX_VILLAGERS, Math.max(0, buf.readVarInt()));
        List<VillagerJobs> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            UUID id = buf.readUUID();
            ResourceLocation assigned = buf.readBoolean() ? buf.readResourceLocation() : null;
            int optionCount = Math.min(MAX_OPTIONS, Math.max(0, buf.readVarInt()));
            List<JobOption> options = new ArrayList<>(optionCount);
            for (int j = 0; j < optionCount; j++) {
                options.add(new JobOption(buf.readResourceLocation(), buf.readVarInt(), buf.readFloat(), buf.readVarInt()));
            }
            float supply = buf.readFloat();
            int needCount = Math.min(MAX_NEEDS, Math.max(0, buf.readVarInt()));
            List<NeedInfo> needs = new ArrayList<>(needCount);
            for (int j = 0; j < needCount; j++) {
                needs.add(new NeedInfo(buf.readResourceLocation(), buf.readFloat(), buf.readVarInt(), buf.readFloat()));
            }
            list.add(new VillagerJobs(id, assigned, options, supply, needs));
        }
        return new JobsPayload(list);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handleClient(JobsPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() != null && context.player().containerMenu instanceof ManagementMenu menu) {
                menu.setJobs(payload.villagers);
            }
        });
    }
}
