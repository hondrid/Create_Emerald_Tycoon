package com.create.EmeraldTycoon.network;

import com.create.EmeraldTycoon.project.BuilderJobs;
import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.JobPlanner;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.ProductionYield;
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
import java.util.List;
import java.util.UUID;

/**
 * Server -> client: what each working villager can produce and what they are set to produce.
 * Options include tiers the villager has not reached yet so the screen can show them locked.
 * Each product lists the items one day of making it uses up. Each villager also carries what they consume:
 * the every-day needs (food) and what their job adds on working days, and how well the village stock covers it.
 * An assignment of JobPlanner.IDLE means the villager rests.
 */
public record JobsPayload(List<VillagerJobs> villagers) implements CustomPacketPayload {

    public static final int MAX_VILLAGERS = 64;
    public static final int MAX_OPTIONS = 16;
    public static final int MAX_NEEDS = 16;
    public static final int MAX_INPUTS = 6;

    public record ItemAmount(ResourceLocation item, float amount) {}

    /**
     * yieldPerDay is the daily simulation's own figure (ProductionYield): baseAmount x levelMult x biomeMult x the
     * village's comfort. levelMult is 1 until the villager has gained levels beyond the product's tier.
     * inputs is what one working day of this product uses up.
     */
    public record JobOption(
            ResourceLocation item,
            int tier,
            float yieldPerDay,
            float baseAmount,
            float levelMult,
            float biomeMult,
            int stock,
            List<ItemAmount> inputs
    ) {}

    /**
     * One thing the villager uses up. job is false for the every-day needs (food) and true for what their job
     * adds on working days (averaged over the unlocked products when it is a random pick).
     * fill is how much of it the village stock covers (1.0 = fully covered).
     */
    public record NeedInfo(ResourceLocation item, float amountPerDay, int stock, float fill, boolean job) {}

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
            ResourceLocation active = JobPlanner.IDLE.equals(assigned) || BuilderJobs.isBuilder(assigned)
                    ? assigned : null;
            List<JobOption> options = new ArrayList<>();
            for (ProfessionTables.Entry entry : all) {
                if (options.size() >= MAX_OPTIONS) {
                    break;
                }
                ResourceLocation id = BuiltInRegistries.ITEM.getKey(entry.item());
                ProductionYield.Breakdown output =
                        ProductionYield.of(entry, reached, biome, economy.getComfortMultiplier());
                List<ItemAmount> inputs = new ArrayList<>();
                for (ProfessionTables.Entry input : entry.inputs()) {
                    if (inputs.size() < MAX_INPUTS) {
                        inputs.add(new ItemAmount(BuiltInRegistries.ITEM.getKey(input.item()), (float) input.amount()));
                    }
                }
                options.add(new JobOption(id, entry.tier(), (float) output.total(), (float) output.base(),
                        (float) output.level(), (float) output.biome(), economy.getItemStock(id), inputs));
                if (entry.tier() <= reached && id.equals(assigned)) {
                    active = id;
                }
            }
            options.sort(Comparator.comparingInt(JobOption::tier));

            // What they consume: every-day needs first, then what their job adds on working days
            List<NeedInfo> needs = new ArrayList<>();
            double weight = 0.0;
            double met = 0.0;
            for (boolean job : new boolean[] {false, true}) {
                List<ProfessionTables.Entry> list = job
                        ? JobPlanner.jobNeeds(economy, villager)
                        : JobPlanner.upkeepNeeds(villager);
                for (ProfessionTables.Entry need : list) {
                    ResourceLocation id = BuiltInRegistries.ITEM.getKey(need.item());
                    int stock = economy.getItemStock(id);
                    double fill = Math.min(1.0, stock / Math.max(1.0, Math.ceil(need.amount())));
                    weight += need.amount();
                    met += need.amount() * fill;
                    if (needs.size() < MAX_NEEDS) {
                        needs.add(new NeedInfo(id, (float) need.amount(), stock, (float) fill, job));
                    }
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
                buf.writeFloat(o.baseAmount());
                buf.writeFloat(o.levelMult());
                buf.writeFloat(o.biomeMult());
                buf.writeVarInt(o.stock());
                List<ItemAmount> inputs = o.inputs().size() > MAX_INPUTS ? o.inputs().subList(0, MAX_INPUTS) : o.inputs();
                buf.writeVarInt(inputs.size());
                for (ItemAmount in : inputs) {
                    buf.writeResourceLocation(in.item());
                    buf.writeFloat(in.amount());
                }
            }
            buf.writeFloat(v.supply());
            List<NeedInfo> needs = v.needs().size() > MAX_NEEDS ? v.needs().subList(0, MAX_NEEDS) : v.needs();
            buf.writeVarInt(needs.size());
            for (NeedInfo n : needs) {
                buf.writeResourceLocation(n.item());
                buf.writeFloat(n.amountPerDay());
                buf.writeVarInt(n.stock());
                buf.writeFloat(n.fill());
                buf.writeBoolean(n.job());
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
                ResourceLocation item = buf.readResourceLocation();
                int tier = buf.readVarInt();
                float yield = buf.readFloat();
                float baseAmount = buf.readFloat();
                float levelMult = buf.readFloat();
                float biomeMult = buf.readFloat();
                int stock = buf.readVarInt();
                int inputCount = Math.min(MAX_INPUTS, Math.max(0, buf.readVarInt()));
                List<ItemAmount> inputs = new ArrayList<>(inputCount);
                for (int k = 0; k < inputCount; k++) {
                    inputs.add(new ItemAmount(buf.readResourceLocation(), buf.readFloat()));
                }
                options.add(new JobOption(item, tier, yield, baseAmount, levelMult, biomeMult, stock, inputs));
            }
            float supply = buf.readFloat();
            int needCount = Math.min(MAX_NEEDS, Math.max(0, buf.readVarInt()));
            List<NeedInfo> needs = new ArrayList<>(needCount);
            for (int j = 0; j < needCount; j++) {
                needs.add(new NeedInfo(buf.readResourceLocation(), buf.readFloat(), buf.readVarInt(), buf.readFloat(), buf.readBoolean()));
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
