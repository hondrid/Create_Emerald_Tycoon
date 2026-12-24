package com.create.EmeraldTycoon.project;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.google.common.collect.ImmutableList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.BlockPosTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.schedule.Activity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Takes a villager off their daily routine while they build.
 *
 * Their work, meet and idle activities keep choosing new places to walk to, so a walk target alone loses. While
 * held, a villager runs an activity with nothing in it: only their core behaviours (walking, doors, swimming,
 * noticing danger) are left, and the only destination is the one given here. A hold has to be renewed; if the
 * Project Block stops doing so (unloaded, broken), the villager goes back to their routine by themselves.
 */
@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class BuilderHold {
    /** Villagers never use this activity themselves (it belongs to piglins), so it is free to borrow. */
    private static final Activity BUILDING = Activity.ADMIRE_ITEM;
    private static final int HOLD_TICKS = 40;

    /** Villager to the game time their hold runs out. */
    private static final Map<UUID, Long> HELD = new HashMap<>();

    private BuilderHold() {}

    /** Sends the villager to {@code standAt}. False if something more urgent has them. */
    public static boolean hold(ServerLevel level, Villager villager, BlockPos standAt, BlockPos lookAt) {
        if (!isFree(level, villager)) {
            release(level, villager);
            return false;
        }
        Brain<Villager> brain = villager.getBrain();
        if (!brain.isActive(BUILDING)) {
            brain.stopAll(level, villager); // drop whatever their routine had them doing
            brain.addActivity(BUILDING, 10, ImmutableList.<BehaviorControl<? super Villager>>of());
            brain.setActiveActivityIfPossible(BUILDING);
        }
        HELD.put(villager.getUUID(), level.getGameTime() + HOLD_TICKS);
        brain.setMemory(MemoryModuleType.LOOK_TARGET, new BlockPosTracker(lookAt));
        if (villager.blockPosition().closerThan(standAt, 1.5)) {
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
        } else {
            brain.setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(standAt, 0.6f, 1));
        }
        return true;
    }

    public static void release(ServerLevel level, Villager villager) {
        if (HELD.remove(villager.getUUID()) == null) return;
        Brain<Villager> brain = villager.getBrain();
        if (brain.isActive(BUILDING)) {
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
            brain.useDefaultActivity(); // idle, which then follows the schedule again
            brain.updateActivityFromSchedule(level.getDayTime(), level.getGameTime());
        }
    }

    /** Sleeping, fleeing, hiding, raids and trading come first. */
    private static boolean isFree(ServerLevel level, Villager villager) {
        Brain<Villager> brain = villager.getBrain();
        return !villager.isSleeping() && !villager.isPassenger() && villager.getTradingPlayer() == null
                && !brain.isActive(Activity.PANIC) && !brain.isActive(Activity.HIDE)
                && level.getRaidAt(villager.blockPosition()) == null;
    }

    @SubscribeEvent
    public static void onEntityTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Villager villager)
                || !(villager.level() instanceof ServerLevel level)) {
            return;
        }
        Long until = HELD.get(villager.getUUID());
        if (until != null && level.getGameTime() > until) {
            release(level, villager);
        }
    }
}
