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
 * (supplies, bed, workstation, village mood) plus the saved diary. The villager menu shows the same profile
 * with the thoughts grouped by category, the daily needs against the village stock and what the score means.
 * Personal comfort decides who litters; the village-wide comfort multiplier still drives prices.
 */
public final class VillagerProfiler {
    private VillagerProfiler() {}

    public static final int MAX_THOUGHTS = 16;
    public static final int MAX_LOG = 60;
    public static final int MAX_NEEDS = 16;

    /** What a thought is about; the villager menu groups and subtotals by this. */
    public enum Category {
        VILLAGE("Village"),
        SUPPLIES("Supplies"),
        HEALTH("Health and food"),
        WISHES("Wishes"),
        HOUSING("Housing"),
        WORK("Work"),
        MOOD("Village mood");

        public final String label;

        Category(String label) {
            this.label = label;
        }
    }

    public record Thought(Category category, String text, float delta) {}

    public record LogLine(int day, String text) {}

    /** One thing the villager uses up each day, against what the village holds. food marks everyday meals. */
    public record Need(ResourceLocation item, int amount, int stock, boolean food) {}

    /**
     * xpFloor and xpNext bracket the current level (xpNext is -1 at the top level). litterBelow is the comfort
     * under which the villager may drop litter, or 0 when littering is switched off.
     */
    public record Profile(
            UUID id,
            String name,
            ResourceLocation professionId,
            int level,
            int xp,
            int xpFloor,
            int xpNext,
            float comfort,
            String moodLabel,
            String job,
            float litterBelow,
            List<Thought> thoughts,
            List<Need> needs,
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
        int villagerLevel = villager.getVillagerData().getLevel();
        float litterBelow = EmeraldTycoonConfig.LITTER_PER_DAY.get() > 0.0
                ? EmeraldTycoonConfig.LITTER_COMFORT_THRESHOLD.get().floatValue() : 0.0f;

        return new Profile(
                villagerId,
                VillagerNames.nameFor(villagerId),
                BuiltInRegistries.VILLAGER_PROFESSION.getKey(profession),
                villagerLevel,
                villager.getVillagerXp(),
                VillagerRoster.levelFloorXp(villagerLevel),
                VillagerRoster.nextLevelXp(villagerLevel),
                comfort,
                moodLabel(comfort),
                jobLabel(economy, villager),
                litterBelow,
                thoughts,
                needs(economy, villager),
                log
        );
    }

    /** What the villager does with their days, in a few words. */
    private static String jobLabel(VillageEconomy economy, Villager villager) {
        VillagerProfession profession = villager.getVillagerData().getProfession();
        if (profession == VillagerProfession.NONE) {
            return "Looking for work";
        }
        if (profession == VillagerProfession.NITWIT || ProfessionTables.producedBy(villager).isEmpty()) {
            return "Has no village work";
        }
        ResourceLocation assigned = economy.getJobAssignment(villager.getUUID());
        if (assigned == null) {
            return "Makes whatever the village needs";
        }
        if (JobPlanner.IDLE.equals(assigned)) {
            return "Resting";
        }
        if (BuilderJobs.isBuilder(assigned)) {
            return "Working on village projects";
        }
        return "Making " + BuiltInRegistries.ITEM.get(assigned).getDescription().getString();
    }

    /** The daily upkeep and job needs with the village's stock beside each one. */
    private static List<Need> needs(VillageEconomy economy, Villager villager) {
        List<Need> out = new ArrayList<>();
        for (ProfessionTables.Entry need : JobPlanner.expectedNeeds(economy, villager)) {
            if (out.size() >= MAX_NEEDS) {
                break;
            }
            ResourceLocation id = BuiltInRegistries.ITEM.getKey(need.item());
            out.add(new Need(id, Math.max(1, (int) Math.ceil(need.amount())), economy.getItemStock(id),
                    VillagerCare.foodTier(need.item()) > 0));
        }
        return out;
    }

    /** Everything on this villager's mind right now; {@link #score} adds it up. */
    private static List<Thought> thoughts(VillageEconomy economy, Villager villager) {
        List<Thought> thoughts = new ArrayList<>();
        float villageComfort = economy.getComfortMultiplier();
        thoughts.add(new Thought(Category.VILLAGE,
                String.format(Locale.ROOT, "The village feels %s (x%.2f comfort)",
                        villageComfort >= 1.0f ? "comfortable" : "uneasy", villageComfort),
                villageComfort - 1.0f));

        // Supplies: how much of this villager's expected daily needs (food, plus their job when working) is covered
        boolean resting = (JobPlanner.IDLE.equals(economy.getJobAssignment(villager.getUUID()))
                || BuilderJobs.isBuilder(economy.getJobAssignment(villager.getUUID())))
                && !ProfessionTables.producedBy(villager).isEmpty();
        if (resting) {
            thoughts.add(new Thought(Category.WORK, BuilderJobs.isBuilder(economy.getJobAssignment(villager.getUUID()))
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
                thoughts.add(new Thought(Category.SUPPLIES, resting ? "Has everything they need" : "Has everything they need to work", 0.10f));
            } else if (satisfaction >= 0.5) {
                thoughts.add(new Thought(Category.SUPPLIES, "Short of " + String.join(", ", missing), -0.05f));
            } else {
                thoughts.add(new Thought(Category.SUPPLIES, "Going without " + String.join(", ", missing), -0.20f));
            }
        }

        // Health and today's meal
        float missingHealth = VillagerCare.missingHealth(villager);
        if (missingHealth > 0.0f) {
            thoughts.add(new Thought(Category.HEALTH,
                    String.format(Locale.ROOT, "Is hurt (%.0f of %.0f health)",
                            villager.getHealth(), villager.getMaxHealth()),
                    -missingHealth * EmeraldTycoonConfig.HEALTH_COMFORT_PENALTY.get().floatValue()));
        }
        int mealTier = VillagerCare.lastMealTier(villager);
        if (mealTier == 0) {
            thoughts.add(new Thought(Category.HEALTH, "Had nothing to eat today", -0.15f));
        } else if (mealTier > 0) {
            String meal = mealTier >= 3 ? "Ate a fine meal" : mealTier == 2 ? "Ate a good meal" : "Ate a plain meal";
            thoughts.add(new Thought(Category.HEALTH, meal, VillagerCare.mealBonus(mealTier)));
        }

        // Wishes: what they are hoping for, and the glow from getting it
        int today = VillagerWishes.today(villager.level());
        int delight = VillagerWishes.delightDaysLeft(villager, today);
        if (delight > 0) {
            thoughts.add(new Thought(Category.WISHES, "Delighted to get what they wished for (" + delight + (delight == 1 ? " day" : " days") + " left)",
                    VillagerWishes.comfortBonus(villager, today)));
        }
        VillagerWishes.Wish wish = VillagerWishes.current(villager, today);
        if (wish != null) {
            thoughts.add(new Thought(Category.WISHES, "Is hoping for " + wish.amount() + "x "
                    + BuiltInRegistries.ITEM.get(wish.item()).getDescription().getString(), 0.0f));
        }

        // Housing
        if (villager.getBrain().getMemory(MemoryModuleType.HOME).isPresent()) {
            thoughts.add(new Thought(Category.HOUSING, "Sleeps in a proper bed", 0.05f));
        } else {
            thoughts.add(new Thought(Category.HOUSING, "Has no bed to call their own", -0.15f));
        }
        if (economy.getVillagerCount() > 0 && economy.getBedCount() < economy.getVillagerCount()) {
            thoughts.add(new Thought(Category.HOUSING, "The village is overcrowded", -0.05f));
        }

        // Work
        VillagerProfession profession = villager.getVillagerData().getProfession();
        if (profession == VillagerProfession.NONE) {
            thoughts.add(new Thought(Category.WORK, "Looking for work", -0.05f));
        } else if (profession != VillagerProfession.NITWIT) {
            if (villager.getBrain().getMemory(MemoryModuleType.JOB_SITE).isPresent()) {
                thoughts.add(new Thought(Category.WORK, "Has a workstation to call their own", 0.05f));
            } else {
                thoughts.add(new Thought(Category.WORK, "Has no workstation", -0.10f));
            }
        }

        // Village mood
        switch (economy.getMoodState()) {
            case FESTIVAL -> thoughts.add(new Thought(Category.MOOD, "Celebrating the village festival", 0.15f));
            case PROTESTING_RIOT -> thoughts.add(new Thought(Category.MOOD, "Angry about conditions in the village", -0.15f));
            case VIOLENT_RIOT -> thoughts.add(new Thought(Category.MOOD, "Caught up in violent unrest", -0.30f));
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
