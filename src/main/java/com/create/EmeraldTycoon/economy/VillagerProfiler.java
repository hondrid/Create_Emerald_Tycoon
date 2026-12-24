package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.project.BuilderJobs;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Builds the "Chronicle" page for one villager: a personal comfort score made of live thoughts
 * (supplies, bed, workstation, village mood) plus the saved diary.
 * Personal comfort decides who litters; the village-wide comfort multiplier still drives prices.
 */
public final class VillagerProfiler {
    private VillagerProfiler() {}

    public static final int MAX_THOUGHTS = 16;
    public static final int MAX_LOG = 60;

    public record Thought(String text, float delta) {}

    public record LogLine(int day, String text) {}

    public record Profile(
            UUID id,
            String name,
            ResourceLocation professionId,
            int level,
            int xp,
            float comfort,
            String moodLabel,
            List<Thought> thoughts,
            List<LogLine> log
    ) {}

    @Nullable
    public static Profile build(ServerLevel level, BlockPos market, VillageEconomy economy, UUID villagerId) {
        Villager villager = VillagerRoster.find(level, market, villagerId);
        if (villager == null) {
            return null;
        }

        List<Thought> thoughts = thoughts(economy, villager);

        float comfort = score(thoughts);
        if (thoughts.size() > MAX_THOUGHTS) {
            thoughts = new ArrayList<>(thoughts.subList(0, MAX_THOUGHTS));
        }

        VillagerProfession profession = villager.getVillagerData().getProfession();
        VillagerLog.flush();
        List<LogLine> log = EconomyDatabaseManager.getVillagerLog(villagerId, MAX_LOG);

        return new Profile(
                villagerId,
                VillagerNames.nameFor(villagerId),
                BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession),
                villager.getVillagerData().getLevel(),
                villager.getVillagerXp(),
                comfort,
                moodLabel(comfort),
                thoughts,
                log
        );
    }

    /** Everything on this villager's mind right now; {@link #score} adds it up. */
    private static List<Thought> thoughts(VillageEconomy economy, Villager villager) {
        List<Thought> thoughts = new ArrayList<>();
        float villageComfort = economy.getComfortMultiplier();
        thoughts.add(new Thought(
                String.format(Locale.ROOT, "The village feels %s (x%.2f comfort)",
                        villageComfort >= 1.0f ? "comfortable" : "uneasy", villageComfort),
                villageComfort - 1.0f));

        // Supplies: how much of this villager's expected daily needs (food, plus their job when working) is covered
        boolean resting = (JobPlanner.IDLE.equals(economy.getJobAssignment(villager.getUUID()))
                || BuilderJobs.isBuilder(economy.getJobAssignment(villager.getUUID())))
                && !ProfessionTables.producedBy(villager).isEmpty();
        if (resting) {
            thoughts.add(new Thought(BuilderJobs.isBuilder(economy.getJobAssignment(villager.getUUID()))
                    ? "Is working on a village project" : "Resting instead of working", 0.0f));
        }
        double weight = 0.0;
        double met = 0.0;
        List<String> missing = new ArrayList<>();
        for (ProfessionTables.Entry need : JobPlanner.expectedNeedsBesidesMeals(economy, villager)) {
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(need.item());
            double fill = Math.min(1.0, economy.getItemStock(id) / Math.max(1.0, Math.ceil(need.amount())));
            weight += need.amount();
            met += need.amount() * fill;
            if (fill < 1.0 && missing.size() < 3) {
                missing.add(need.item().getDescription().getString());
            }
        }
        if (weight > 0.0) {
            double satisfaction = met / weight;
            if (satisfaction >= 0.999) {
                thoughts.add(new Thought(resting ? "Has everything they need" : "Has everything they need to work", 0.10f));
            } else if (satisfaction >= 0.5) {
                thoughts.add(new Thought("Short of " + String.join(", ", missing), -0.05f));
            } else {
                thoughts.add(new Thought("Going without " + String.join(", ", missing), -0.20f));
            }
        }

        // Health and today's meal
        float missingHealth = VillagerCare.missingHealth(villager);
        if (missingHealth > 0.0f) {
            thoughts.add(new Thought(
                    String.format(Locale.ROOT, "Is hurt (%.0f of %.0f health)",
                            villager.getHealth(), villager.getMaxHealth()),
                    -missingHealth * EmeraldTycoonConfig.HEALTH_COMFORT_PENALTY.get().floatValue()));
        }
        int mealTier = VillagerCare.lastMealTier(villager);
        if (mealTier == 0) {
            thoughts.add(new Thought("Had nothing to eat today", -0.15f));
        } else if (mealTier > 0) {
            String meal = mealTier >= 3 ? "Ate a fine meal" : mealTier == 2 ? "Ate a good meal" : "Ate a plain meal";
            thoughts.add(new Thought(meal, VillagerCare.mealBonus(mealTier)));
        }

        // Housing
        if (villager.getBrain().getMemory(MemoryModuleType.HOME).isPresent()) {
            thoughts.add(new Thought("Sleeps in a proper bed", 0.05f));
        } else {
            thoughts.add(new Thought("Has no bed to call their own", -0.15f));
        }
        if (economy.getVillagerCount() > 0 && economy.getBedCount() < economy.getVillagerCount()) {
            thoughts.add(new Thought("The village is overcrowded", -0.05f));
        }

        // Work
        VillagerProfession profession = villager.getVillagerData().getProfession();
        if (profession == VillagerProfession.NONE) {
            thoughts.add(new Thought("Looking for work", -0.05f));
        } else if (profession != VillagerProfession.NITWIT) {
            if (villager.getBrain().getMemory(MemoryModuleType.JOB_SITE).isPresent()) {
                thoughts.add(new Thought("Has a workstation to call their own", 0.05f));
            } else {
                thoughts.add(new Thought("Has no workstation", -0.10f));
            }
        }

        // Village mood
        switch (economy.getMoodState()) {
            case FESTIVAL -> thoughts.add(new Thought("Celebrating the village festival", 0.15f));
            case PROTESTING_RIOT -> thoughts.add(new Thought("Angry about conditions in the village", -0.15f));
            case VIOLENT_RIOT -> thoughts.add(new Thought("Caught up in violent unrest", -0.30f));
            default -> { }
        }
        return thoughts;
    }

    private static float score(List<Thought> thoughts) {
        float comfort = 1.0f;
        for (Thought thought : thoughts) {
            comfort += thought.delta();
        }
        return Mth.clamp(comfort, 0.10f, 2.00f);
    }

    /** The comfort score shown on the Chronicle page, without loading the diary. */
    public static float personalComfort(VillageEconomy economy, Villager villager) {
        return score(thoughts(economy, villager));
    }

    public static String moodLabel(float comfort) {
        if (comfort < 0.70f) return "Miserable";
        if (comfort < 0.90f) return "Unhappy";
        if (comfort < 1.10f) return "Content";
        if (comfort < 1.30f) return "Happy";
        return "Joyful";
    }
}
