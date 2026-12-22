package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.List;
import java.util.UUID;

/** Marking entities as travelling, and finding the animals that can carry a trip. */
public final class Travellers {
    private static final String TRIP = "EmeraldTripId";
    private static final String GENERATION = "EmeraldTripGeneration";
    private static final String PREVIOUS_NO_AI = "EmeraldTripNoAi";
    private static final String PREVIOUS_INVULNERABLE = "EmeraldTripInvulnerable";

    public static final TagKey<EntityType<?>> TRANSPORT_ANIMALS = TagKey.create(Registries.ENTITY_TYPE,
            ResourceLocation.fromNamespaceAndPath(EmeraldTycoonMain.MODID, "transport_animals"));

    private Travellers() {}

    public static boolean isTraveller(Entity entity) {
        return entity.getPersistentData().hasUUID(TRIP);
    }

    @Nullable
    static UUID tripOf(Entity entity) {
        CompoundTag data = entity.getPersistentData();
        return data.hasUUID(TRIP) ? data.getUUID(TRIP) : null;
    }

    static int generationOf(Entity entity) {
        return entity.getPersistentData().getInt(GENERATION);
    }

    static void setGeneration(Entity entity, int generation) {
        entity.getPersistentData().putInt(GENERATION, generation);
    }

    /** The same for an entity that is only data at the moment. */
    static void setGeneration(CompoundTag entity, int generation) {
        CompoundTag data = entity.getCompound("NeoForgeData");
        data.putInt(GENERATION, generation);
        entity.put("NeoForgeData", data);
    }

    /** Adult horses, mules and the like around a market that aren't already on a trip. */
    public static List<AbstractHorse> transportAnimals(ServerLevel level, BlockPos center) {
        AABB box = new AABB(center).inflate(EmeraldTycoonConfig.CENSUS_RADIUS.get());
        return level.getEntitiesOfClass(AbstractHorse.class, box, animal -> animal.isAlive() && !animal.isBaby()
                && animal.getType().is(TRANSPORT_ANIMALS) && !isTraveller(animal));
    }

    /** Why this animal can't be taken, or an empty string when it can. */
    static String unavailableReason(AbstractHorse animal) {
        if (EmeraldTycoonConfig.CARAVAN_NEEDS_TAMED_ANIMALS.get() && !animal.isTamed()) return "not tamed";
        if (animal.isLeashed()) return "on a lead";
        if (animal.isVehicle()) return "being ridden";
        return "";
    }

    static void enlist(Mob mob, UUID tripId) {
        if (mob.isSleeping()) mob.stopSleeping();
        mob.stopRiding();
        CompoundTag data = mob.getPersistentData();
        data.putUUID(TRIP, tripId);
        data.putInt(GENERATION, 0);
        data.putBoolean(PREVIOUS_NO_AI, mob.isNoAi());
        data.putBoolean(PREVIOUS_INVULNERABLE, mob.isInvulnerable());
        mob.setInvulnerable(true);
    }

    static void release(Mob mob) {
        CompoundTag data = mob.getPersistentData();
        unleash(mob);
        mob.clearFire();
        mob.setNoAi(data.getBoolean(PREVIOUS_NO_AI));
        mob.setInvulnerable(data.getBoolean(PREVIOUS_INVULNERABLE));
        data.remove(TRIP);
        data.remove(GENERATION);
        data.remove(PREVIOUS_NO_AI);
        data.remove(PREVIOUS_INVULNERABLE);
        mob.getNavigation().stop();
        if (mob instanceof Villager villager) {
            villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            villager.getBrain().eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
        }
    }

    /** Takes off a lead the trip put on, without dropping a lead item. */
    static void unleash(Mob mob) {
        if (mob.isLeashed()) {
            mob.dropLeash(true, false);
        }
    }

    /** Lets go of anything claimed in a village that was only visited. Claims nearer home are kept. */
    static void forgetVisit(Villager villager, BlockPos visited, BlockPos home, double radius) {
        forgetVisit(villager, MemoryModuleType.HOME, visited, home, radius);
        forgetVisit(villager, MemoryModuleType.JOB_SITE, visited, home, radius);
        forgetVisit(villager, MemoryModuleType.POTENTIAL_JOB_SITE, visited, home, radius);
        forgetVisit(villager, MemoryModuleType.MEETING_POINT, visited, home, radius);
    }

    private static void forgetVisit(Villager villager, MemoryModuleType<GlobalPos> memory, BlockPos visited,
                                    BlockPos home, double radius) {
        villager.getBrain().getMemory(memory).ifPresent(at -> {
            double fromVisited = at.pos().distSqr(visited);
            if (fromVisited <= radius * radius && fromVisited < at.pos().distSqr(home)) {
                forget(villager, memory);
            }
        });
    }

    /** Gives up the villager's bed, workstation and meeting point, for someone who is moving away. */
    static void forgetHome(Villager villager) {
        forget(villager, MemoryModuleType.HOME);
        forget(villager, MemoryModuleType.JOB_SITE);
        forget(villager, MemoryModuleType.POTENTIAL_JOB_SITE);
        forget(villager, MemoryModuleType.MEETING_POINT);
    }

    private static void forget(Villager villager, MemoryModuleType<GlobalPos> memory) {
        villager.releasePoi(memory);
        villager.getBrain().eraseMemory(memory);
    }
}
