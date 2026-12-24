package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.project.BuilderJobs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides what a villager is doing today and what that costs.
 *
 * Every villager always needs the shared "common" items (food). Only on a working day do they also use up their
 * profession's supplies and the inputs of the product they are making. A villager set to idle, an unemployed
 * villager and a nitwit only need the common items.
 */
public final class JobPlanner {
    private JobPlanner() {}

    /** Stored as a villager's job assignment to mean "rest instead of working". */
    public static final ResourceLocation IDLE =
            ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "idle");

    /** Today's job: the product being made, or null when idle. */
    public record Plan(@Nullable ProfessionTables.Entry product) {
        public boolean idle() {
            return product == null;
        }
    }

    private static final Plan IDLE_PLAN = new Plan(null);

    /** The assigned product, idle, or (for no assignment, or one that is no longer unlocked) a random pick. */
    public static Plan plan(VillageEconomy economy, Villager villager, RandomSource random) {
        List<ProfessionTables.Entry> pool = ProfessionTables.producedBy(villager);
        if (pool.isEmpty()) {
            return IDLE_PLAN;
        }
        ResourceLocation assigned = economy.getJobAssignment(villager.getUUID());
        if (IDLE.equals(assigned) || BuilderJobs.isBuilder(assigned)) {
            return IDLE_PLAN; // builders give up their own production
        }
        ProfessionTables.Entry chosen = find(pool, assigned);
        return new Plan(chosen != null ? chosen : pool.get(random.nextInt(pool.size())));
    }

    /** What the villager uses up on a day with this exact plan. */
    public static List<ProfessionTables.Entry> needs(Villager villager, Plan plan) {
        Map<Item, Double> sum = new LinkedHashMap<>();
        add(sum, ProfessionTables.upkeep(villager), 1.0);
        if (!plan.idle()) {
            add(sum, ProfessionTables.suppliesFor(villager), 1.0);
            add(sum, plan.product().inputs(), 1.0);
        }
        return toEntries(sum);
    }

    /** Like {@link #needs} but without the everyday food, which is served as a meal. */
    public static List<ProfessionTables.Entry> needsBesidesMeals(Villager villager, Plan plan) {
        Map<Item, Double> sum = new LinkedHashMap<>();
        add(sum, nonFoodUpkeep(villager), 1.0);
        if (!plan.idle()) {
            add(sum, ProfessionTables.suppliesFor(villager), 1.0);
            add(sum, plan.product().inputs(), 1.0);
        }
        return toEntries(sum);
    }

    /** Like {@link #expectedNeeds} but without the everyday food. */
    public static List<ProfessionTables.Entry> expectedNeedsBesidesMeals(VillageEconomy economy, Villager villager) {
        Map<Item, Double> sum = new LinkedHashMap<>();
        add(sum, nonFoodUpkeep(villager), 1.0);
        add(sum, jobNeeds(economy, villager), 1.0);
        return toEntries(sum);
    }

    private static List<ProfessionTables.Entry> nonFoodUpkeep(Villager villager) {
        return ProfessionTables.upkeep(villager).stream()
                .filter(e -> VillagerCare.foodTier(e.item()) == 0)
                .toList();
    }

    /** What the villager needs whatever they do (food). */
    public static List<ProfessionTables.Entry> upkeepNeeds(Villager villager) {
        Map<Item, Double> sum = new LinkedHashMap<>();
        add(sum, ProfessionTables.upkeep(villager), 1.0);
        return toEntries(sum);
    }

    /**
     * What a working day is expected to cost: profession supplies plus the inputs of the assigned product, or the
     * average over every unlocked product when it is a random pick. Empty when idle or without a job.
     */
    public static List<ProfessionTables.Entry> jobNeeds(VillageEconomy economy, Villager villager) {
        List<ProfessionTables.Entry> pool = ProfessionTables.producedBy(villager);
        if (pool.isEmpty()) {
            return List.of();
        }
        ResourceLocation assigned = economy.getJobAssignment(villager.getUUID());
        if (IDLE.equals(assigned) || BuilderJobs.isBuilder(assigned)) {
            return List.of();
        }
        Map<Item, Double> sum = new LinkedHashMap<>();
        add(sum, ProfessionTables.suppliesFor(villager), 1.0);
        ProfessionTables.Entry chosen = find(pool, assigned);
        if (chosen != null) {
            add(sum, chosen.inputs(), 1.0);
        } else {
            for (ProfessionTables.Entry product : pool) {
                add(sum, product.inputs(), 1.0 / pool.size());
            }
        }
        return toEntries(sum);
    }

    /** Upkeep plus expected job needs; used for the village's target stock. */
    public static List<ProfessionTables.Entry> expectedNeeds(VillageEconomy economy, Villager villager) {
        Map<Item, Double> sum = new LinkedHashMap<>();
        add(sum, upkeepNeeds(villager), 1.0);
        add(sum, jobNeeds(economy, villager), 1.0);
        return toEntries(sum);
    }

    @Nullable
    private static ProfessionTables.Entry find(List<ProfessionTables.Entry> pool, @Nullable ResourceLocation assigned) {
        if (assigned == null) {
            return null;
        }
        for (ProfessionTables.Entry entry : pool) {
            if (BuiltInRegistries.ITEM.getKey(entry.item()).equals(assigned)) {
                return entry;
            }
        }
        return null;
    }

    private static void add(Map<Item, Double> sum, List<ProfessionTables.Entry> entries, double scale) {
        for (ProfessionTables.Entry entry : entries) {
            sum.merge(entry.item(), entry.amount() * scale, Double::sum);
        }
    }

    private static List<ProfessionTables.Entry> toEntries(Map<Item, Double> sum) {
        List<ProfessionTables.Entry> out = new ArrayList<>(sum.size());
        sum.forEach((item, amount) -> out.add(new ProfessionTables.Entry(item, 1, amount)));
        return out;
    }
}
