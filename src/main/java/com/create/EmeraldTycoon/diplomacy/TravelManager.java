package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.BiomePriceManager;
import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.MarketCategory;
import com.create.EmeraldTycoon.economy.MarketPricingEngine;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.economy.VillagerLog;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.menu.GeneralMarketMenu;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityStruckByLightningEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Runs trips. While a member is in loaded chunks it really walks. Once it reaches the edge of the simulated
 * area it is kept as data instead, and is placed at the other end when the arrival day comes, so nobody
 * can get stuck in an unloaded chunk.
 */
@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class TravelManager {
    /** Loads the place where members are about to be put down; expires by itself. */
    private static final TicketType<ChunkPos> ARRIVAL_TICKET =
            TicketType.create("emeraldtycoon_arrival", Comparator.comparingLong(ChunkPos::toLong), 200);

    private static final int STAGE_CHECK_INTERVAL = 20;
    private static final int WAYPOINT_INTERVAL = 20;
    private static final int SNAPSHOT_INTERVAL = 100;
    private static final int MISSING_LIMIT = 200;
    private static final double WAYPOINT_STEP = 24.0;
    private static final double GATHERED_DISTANCE = 6.0;
    private static final double ARRIVED_DISTANCE = 16.0;

    private TravelManager() {}

    // ------------------------------------------------------------------ events

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        ServerLevel level = server.overworld();
        TripSavedData data = TripSavedData.get(level);
        if (data.isEmpty()) return;

        int tick = server.getTickCount();
        for (Trip trip : data.trips()) {
            if (tick % STAGE_CHECK_INTERVAL == 0) {
                advance(level, data, trip);
            }
            driveMembers(level, data, trip, tick);
            if (trip.members.isEmpty()) {
                // Everyone is settled (or was killed by a command): hand back anything still carried
                if (!trip.stage.isFinal()) {
                    trip.stage = Trip.Stage.FINISH_HOME;
                    enter(level, data, trip);
                }
                data.remove(trip.id);
            }
        }
    }

    /** Throws away an outdated copy of a member that was saved in a chunk before the trip moved on. */
    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Entity entity = event.getEntity();
        UUID tripId = Travellers.tripOf(entity);
        if (tripId == null) return;
        Trip trip = TripSavedData.get(level).trip(tripId);
        Trip.Member member = trip != null ? trip.member(entity.getUUID()) : null;
        if (member == null || member.stored || member.generation != Travellers.generationOf(entity)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent.EntityInteract event) {
        if (!event.getLevel().isClientSide() && Travellers.isTraveller(event.getTarget())) {
            refuse(event.getEntity(), event.getTarget());
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (!event.getLevel().isClientSide() && Travellers.isTraveller(event.getTarget())) {
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
        }
    }

    private static void refuse(net.minecraft.world.entity.player.Player player, Entity target) {
        player.displayClientMessage(Component.literal(target.getDisplayName().getString() + " is travelling.")
                .withStyle(ChatFormatting.YELLOW), true);
    }

    @SubscribeEvent
    public static void onLightning(EntityStruckByLightningEvent event) {
        if (Travellers.isTraveller(event.getEntity())) {
            event.setCanceled(true);
        }
    }

    /** Only reachable through commands, since travellers are invulnerable. */
    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level)) return;
        UUID tripId = Travellers.tripOf(event.getEntity());
        if (tripId == null) return;
        TripSavedData data = TripSavedData.get(level);
        Trip trip = data.trip(tripId);
        if (trip != null && trip.members.removeIf(m -> m.id.equals(event.getEntity().getUUID()))) {
            data.setDirty();
        }
    }

    // ------------------------------------------------------------------ stages

    private static void advance(ServerLevel level, TripSavedData data, Trip trip) {
        int today = today(level);
        if (today != trip.lastDay) {
            // /time set can move the clock backwards; only forward days count as travel
            trip.progress += Math.max(0, today - trip.lastDay);
            trip.lastDay = today;
            data.setDirty();
        }
        Trip.Stage target = trip.stageAt(trip.progress);
        while (!trip.stage.isFinal() && trip.stage.ordinal() < target.ordinal()) {
            trip.stage = trip.nextStage();
            data.setDirty();
            enter(level, data, trip);
        }
    }

    /** One-off work when a trip reaches a new stage. */
    private static void enter(ServerLevel level, TripSavedData data, Trip trip) {
        switch (trip.stage) {
            case OUTBOUND -> log(level, trip.originVillage, trip, "Set out for " + villageName(trip.destVillage) + ".");
            case TRADING -> trade(level, data, trip);
            case RETURNING -> log(level, trip.originVillage, trip, "Started home from " + villageName(trip.destVillage) + ".");
            case FINISH_HOME -> unload(level, data, trip);
            case FINISH_DEST -> settle(level, data, trip);
            default -> { }
        }
    }

    /** The arrival day: sell the cargo, then buy what was asked for. All of it is bookkeeping. */
    private static void trade(ServerLevel level, TripSavedData data, Trip trip) {
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        VillageEconomy market = saveData.getMarketPositions().contains(trip.destMarket)
                ? saveData.getEconomy(trip.destVillage) : null;
        if (market == null) {
            report(level, data, trip, "Found no market at " + villageName(trip.destVillage) + " and is turning back.",
                    ChatFormatting.YELLOW);
            return;
        }

        VillageEconomySaveData.MarketInfo info = saveData.getMarketInfo(trip.destMarket);
        if (market.getNeedTargets().isEmpty() && info != null && !info.needs().isEmpty()) {
            market.setNeeds(info.needs(), -1L); // the village isn't loaded: use what it wanted last time
        }
        MarketCategory.BiomeMultipliers biome = BiomePriceManager.resolve(level.getBiome(trip.destMarket));
        Map<net.minecraft.world.entity.npc.VillagerProfession, Integer> census = Map.of();

        int sold = 0;
        long earned = 0L;
        for (Trip.Goods goods : trip.cargo) {
            while (goods.count > 0) {
                long pay = MarketPricingEngine.calculateInputTotalFragments(market, goods.stack, 1, biome, census);
                if (pay <= 0L || !market.removeEmeraldFragments(pay)) break;
                market.addStack(goods.stack, 1);
                goods.count--;
                sold++;
                earned += pay;
            }
        }
        trip.cargo.removeIf(goods -> goods.count <= 0);
        trip.purse += earned;

        int bought = 0;
        long spent = 0L;
        boolean refused = !trip.wants.isEmpty() && market.areExportsBlocked();
        if (!refused) {
            for (Trip.Goods want : trip.wants) {
                int left = want.count;
                for (ItemStack goods : market.stockedStacks(want.stack.getItem())) {
                    if (!ItemData.matchesFilter(goods, want.stack)) continue;
                    while (left > 0 && market.getStackCount(goods) > 0) {
                        long price = MarketPricingEngine.calculateExportTotalFragments(market, goods, 1, biome, census);
                        if (price > trip.purse || !market.removeStack(goods, 1)) break;
                        trip.purse -= price;
                        market.addEmeraldFragments(price);
                        Trip.Goods.merge(trip.bought, goods, 1);
                        left--;
                        bought++;
                        spent += price;
                    }
                }
            }
        }

        VillageMarketUpdater.refreshComfortAndMood(level, market);
        saveData.markEconomyDirty();
        EconomyDatabaseManager.syncVillageToDatabase(market);
        report(level, data, trip, "Sold " + sold + " items for " + GeneralMarketMenu.formatFragments(earned)
                + ", bought " + bought + " for " + GeneralMarketMenu.formatFragments(spent)
                + (refused ? " (the village refused to sell)" : "") + ".", ChatFormatting.AQUA);
    }

    /** Back home: everything carried goes into the village stock and bank. */
    private static void unload(ServerLevel level, TripSavedData data, Trip trip) {
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        VillageEconomy home = saveData.getOrCreateEconomy(trip.originVillage, today(level));
        int items = 0;
        for (List<Trip.Goods> list : List.of(trip.cargo, trip.bought)) {
            for (Trip.Goods goods : list) {
                home.addStack(goods.stack, goods.count);
                items += goods.count;
            }
            list.clear();
        }
        long coins = trip.purse;
        home.addEmeraldFragments(coins);
        trip.purse = 0L;
        VillageMarketUpdater.refreshComfortAndMood(level, home);
        saveData.markEconomyDirty();
        EconomyDatabaseManager.syncVillageToDatabase(home);
        if (trip.progress <= 0) {
            report(level, data, trip, "Trip called off before it left.", ChatFormatting.YELLOW);
        } else if (trip.type == Trip.Type.CARAVAN) {
            report(level, data, trip, "Caravan is home with " + items + " items and "
                    + GeneralMarketMenu.formatFragments(coins) + ".", ChatFormatting.GREEN);
        } else {
            report(level, data, trip, "Migration abandoned: nobody was left to make it.", ChatFormatting.YELLOW);
        }
    }

    private static void settle(ServerLevel level, TripSavedData data, Trip trip) {
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        VillageEconomy home = saveData.getEconomy(trip.originVillage);
        VillageEconomy next = saveData.getEconomy(trip.destVillage);
        if (home != null && next != null) {
            for (Trip.Member member : trip.members) {
                ResourceLocation job = member.villager ? home.getJobAssignment(member.id) : null;
                if (job != null) {
                    next.setJobAssignment(member.id, job);
                    home.setJobAssignment(member.id, null);
                }
            }
        }
        log(level, trip.destVillage, trip, "Moved here from " + villageName(trip.originVillage) + ".");
        report(level, data, trip, "Migrants arrived at " + villageName(trip.destVillage) + ".", ChatFormatting.GREEN);
    }

    /** Stops a trip that hasn't left yet and gives everything back. */
    static void cancel(ServerLevel level, TripSavedData data, Trip trip) {
        trip.stage = Trip.Stage.FINISH_HOME;
        enter(level, data, trip);
        data.setDirty();
    }

    // ------------------------------------------------------------------ members

    private static void driveMembers(ServerLevel level, TripSavedData data, Trip trip, int tick) {
        for (int i = trip.members.size() - 1; i >= 0; i--) {
            Trip.Member member = trip.members.get(i);
            BlockPos anchor = trip.anchor();
            Entity entity = level.getEntity(member.id);

            if (member.stored) {
                if (entity != null) {
                    entity.discard(); // outdated copy
                    continue;
                }
                boolean finishing = trip.stage.isFinal();
                boolean waiting = trip.stage == Trip.Stage.PREPARING || trip.stage == Trip.Stage.TRADING;
                if (!finishing && !waiting) continue; // on the road
                if (EntityType.by(member.snapshot).isEmpty()) {
                    // e.g. the mod that added this animal was removed; don't keep the trip open for ever
                    EmeraldTycoonMain.LOGGER.warn("Dropping traveller {} ({}): unknown entity", member.name, member.id);
                    trip.members.remove(i);
                    data.setDirty();
                    continue;
                }
                if (finishing && tick % STAGE_CHECK_INTERVAL == 0) {
                    ChunkPos chunk = new ChunkPos(anchor);
                    level.getChunkSource().addRegionTicket(ARRIVAL_TICKET, chunk, 2, chunk);
                }
                if (tick % STAGE_CHECK_INTERVAL == 0 && isReady(level, anchor)) {
                    Mob placed = place(level, member, anchor, i);
                    data.setDirty();
                    if (placed != null && finishing) {
                        arrive(trip, placed);
                        trip.members.remove(i);
                    }
                }
                continue;
            }

            if (!(entity instanceof Mob mob) || !mob.isAlive()) {
                if (++member.missingTicks > MISSING_LIMIT) {
                    // Unloaded before we could store it: fall back on the last snapshot
                    member.stored = true;
                    member.generation++;
                    member.missingTicks = 0;
                    data.setDirty();
                }
                continue;
            }
            member.missingTicks = 0;

            double distance = horizontalDistance(mob, anchor);
            boolean there = distance <= (trip.stage == Trip.Stage.TRADING || trip.stage.isFinal()
                    ? ARRIVED_DISTANCE : GATHERED_DISTANCE);
            // Leaving the simulated area: carry on as data. Someone already in place can stay as they are
            if (!there && !level.isPositionEntityTicking(mob.blockPosition())) {
                store(data, member, mob);
                continue;
            }

            mob.setPortalCooldown();
            switch (trip.stage) {
                case PREPARING, OUTBOUND, RETURNING -> {
                    if (there) {
                        hold(mob);
                    } else {
                        walk(level, member, mob, anchor, tick);
                    }
                }
                case TRADING -> {
                    if (there) {
                        hold(mob);
                    } else {
                        store(data, member, mob); // didn't make it in time
                        continue;
                    }
                }
                case FINISH_HOME, FINISH_DEST -> {
                    if (there) {
                        arrive(trip, mob);
                        trip.members.remove(i);
                        data.setDirty();
                    } else {
                        store(data, member, mob);
                    }
                    continue;
                }
            }
            if (tick % SNAPSHOT_INTERVAL == 0) {
                member.refresh(mob);
                data.setDirty();
            }
        }
    }

    private static void arrive(Trip trip, Mob mob) {
        if (trip.stage == Trip.Stage.FINISH_DEST && mob instanceof Villager villager) {
            Travellers.forgetHome(villager); // anything claimed along the way
        }
        Travellers.release(mob);
    }

    private static void walk(ServerLevel level, Trip.Member member, Mob mob, BlockPos anchor, int tick) {
        if (mob.isNoAi()) mob.setNoAi(false);
        if (mob.isSleeping()) mob.stopSleeping();

        boolean repath = member.waypoint == null || tick % WAYPOINT_INTERVAL == 0;
        if (repath) {
            member.waypoint = waypoint(level, mob, anchor);
        }
        if (mob instanceof Villager villager) {
            // Set every tick, so the villager's own routine never takes over the walk
            villager.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(member.waypoint, 0.5F, 1));
            villager.getBrain().eraseMemory(MemoryModuleType.CANT_REACH_WALK_TARGET_SINCE);
        } else if (repath) {
            mob.getNavigation().moveTo(member.waypoint.getX() + 0.5, member.waypoint.getY(),
                    member.waypoint.getZ() + 0.5, 1.0);
        }
    }

    /** A point a short way along the line to the anchor, since pathfinding only reaches so far. */
    private static BlockPos waypoint(ServerLevel level, Mob mob, BlockPos anchor) {
        double dx = anchor.getX() + 0.5 - mob.getX();
        double dz = anchor.getZ() + 0.5 - mob.getZ();
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length <= WAYPOINT_STEP) return anchor;
        int x = (int) Math.floor(mob.getX() + dx / length * WAYPOINT_STEP);
        int z = (int) Math.floor(mob.getZ() + dz / length * WAYPOINT_STEP);
        BlockPos probe = new BlockPos(x, mob.blockPosition().getY(), z);
        if (!level.isLoaded(probe)) return probe;
        return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
    }

    /** Stands still at the meeting spot without wandering off. */
    private static void hold(Mob mob) {
        if (mob.isNoAi() || !(mob.onGround() || mob.isInWater())) return;
        mob.getNavigation().stop();
        if (mob instanceof Villager villager) {
            villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        }
        mob.setDeltaMovement(Vec3.ZERO);
        mob.setNoAi(true);
    }

    private static void store(TripSavedData data, Trip.Member member, Mob mob) {
        if (mob.isSleeping()) mob.stopSleeping();
        mob.stopRiding();
        mob.ejectPassengers();
        if (member.refresh(mob)) {
            member.stored = true;
            member.generation++;
            member.waypoint = null;
            mob.discard();
            data.setDirty();
        }
    }

    /** Puts a stored member back into the world next to the anchor. */
    private static Mob place(ServerLevel level, Trip.Member member, BlockPos anchor, int index) {
        Entity entity = EntityType.create(member.snapshot.copy(), level).orElse(null);
        if (!(entity instanceof Mob mob)) {
            EmeraldTycoonMain.LOGGER.warn("Could not restore traveller {} ({})", member.name, member.id);
            return null;
        }
        BlockPos spot = findSpot(level, mob, anchor, index);
        mob.moveTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, mob.getYRot(), 0.0F);
        mob.setDeltaMovement(Vec3.ZERO);
        mob.resetFallDistance();
        Travellers.setGeneration(mob, member.generation);
        member.stored = false; // before adding, or the join check would reject it
        if (!level.addFreshEntity(mob)) {
            member.stored = true;
            return null;
        }
        return mob;
    }

    /** A free spot with solid footing near the market; different members get different spots. */
    private static BlockPos findSpot(ServerLevel level, Mob mob, BlockPos anchor, int index) {
        int skip = index;
        BlockPos fallback = anchor.above();
        for (int radius = 1; radius <= 8; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    for (int dy = 3; dy >= -6; dy--) {
                        BlockPos pos = anchor.offset(dx, dy, dz);
                        BlockState floor = level.getBlockState(pos.below());
                        if (!floor.isFaceSturdy(level, pos.below(), Direction.UP)
                                || !level.getFluidState(pos).isEmpty()) {
                            continue;
                        }
                        mob.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                        if (!level.noCollision(mob)) continue;
                        if (skip-- <= 0) return pos;
                        fallback = pos;
                        break;
                    }
                }
            }
        }
        return fallback;
    }

    // ------------------------------------------------------------------ helpers

    private static boolean isReady(ServerLevel level, BlockPos pos) {
        return level.areEntitiesLoaded(new ChunkPos(pos).toLong()) && level.isPositionEntityTicking(pos);
    }

    private static double horizontalDistance(Entity entity, BlockPos pos) {
        double dx = pos.getX() + 0.5 - entity.getX();
        double dz = pos.getZ() + 0.5 - entity.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    static int today(ServerLevel level) {
        return (int) (level.getDayTime() / 24000L);
    }

    static String villageName(UUID villageId) {
        return "Village #" + villageId.toString().substring(0, 8);
    }

    /** A line in the chronicle of every villager on the trip. */
    static void log(ServerLevel level, UUID villageId, Trip trip, String text) {
        for (Trip.Member member : trip.members) {
            if (member.villager) {
                VillagerLog.add(villageId, member.id, today(level), text);
            }
        }
    }

    private static void report(ServerLevel level, TripSavedData data, Trip trip, String text, ChatFormatting color) {
        data.report(trip.originVillage, today(level), text);
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(trip.owner);
        if (owner != null) {
            owner.sendSystemMessage(Component.literal("[" + villageName(trip.originVillage) + "] " + text)
                    .withStyle(color));
        }
    }
}
