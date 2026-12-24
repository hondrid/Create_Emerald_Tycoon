package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.project.BuilderJobs;
import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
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
import net.neoforged.neoforge.event.entity.EntityMountEvent;
import net.neoforged.neoforge.event.entity.EntityStruckByLightningEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Runs trips. While a member is in loaded chunks it really walks. Once it reaches the edge of the simulated
 * area it is kept as data instead, so nobody can get stuck in an unloaded chunk. The party's position moves on
 * along the route, and members reappear there when a player is near enough for it to be simulated. Anyone
 * still missing on the arrival day is placed at the destination. Parties follow their waypoints, and wait
 * at a village's inn if it has one. For trips by train, {@link TrainTravel} covers the way between the stations.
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
    /** Anyone this close to an inn marker counts as being at the inn. */
    private static final double INN_DISTANCE = 20.0;
    /** How close counts as having passed a waypoint. */
    private static final double WAYPOINT_REACHED = 5.0;
    /** The same for a point of an automatic route, which may be up a tree or in a pond. */
    private static final double FOUND_POINT_REACHED = 16.0;
    /** Someone who gets no nearer to a point for this long tries the next one instead. */
    private static final int STUCK_LIMIT = 1200;
    /** An animal further than this from its villager heads towards them. */
    private static final double LEAD_SLACK = 3.0;
    /** Longest distance at which a lead is put on. */
    private static final double LEAD_ATTACH = 6.0;
    /** Vanilla snaps a lead past 10 blocks, so the animal is moved up before that. */
    private static final double LEAD_LIMIT = 7.0;
    /** An animal not yet on its lead walks over, unless it is further off than this. */
    private static final double LEAD_FETCH_LIMIT = 32.0;

    /** Days to go on waiting for a train before the trip carries on without one. */
    private static final int TRAIN_PATIENCE_DAYS = 3;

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
                if (trip.isOnTheMove() && !trip.byTrain) {
                    updatePosition(level, data, trip);
                }
            }
            driveMembers(level, data, trip, tick);
            if (trip.members.isEmpty()) {
                // Everyone is settled (or was killed by a command): hand back anything still carried
                if (!trip.stage.isFinal()) {
                    trip.stage = Trip.Stage.FINISH_HOME;
                    enter(level, data, trip);
                }
                // Goods stay on the trip until the home village can be read and takes them
                if (!holdsUndelivered(trip)) {
                    data.remove(trip.id);
                } else if (tick % STAGE_CHECK_INTERVAL == 0) {
                    unload(level, data, trip);
                }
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
        if (!isCurrent(member, entity)) {
            event.setCanceled(true);
        } else if (event.loadedFromDisk() && entity instanceof Mob mob) {
            mob.setLeashData(null); // put back on the next tick; restoring it could drop a lead item
        }
    }

    /** False for an outdated copy of a member. */
    private static boolean isCurrent(Trip.Member member, Entity entity) {
        return member != null && !member.stored && member.generation == Travellers.generationOf(entity);
    }

    /**
     * Boats and minecarts would otherwise scoop travellers up, and mounting snaps a lead. Only trains and
     * platform seats are allowed, and only on a trip by train.
     */
    @SubscribeEvent
    public static void onMount(EntityMountEvent event) {
        if (!event.isMounting() || !(event.getLevel() instanceof ServerLevel level)) return;
        Entity rider = event.getEntityMounting();
        UUID tripId = Travellers.tripOf(rider);
        if (tripId == null) return;
        Trip trip = TripSavedData.get(level).trip(tripId);
        Trip.Member member = trip != null ? trip.member(rider.getUUID()) : null;
        boolean allowed = isCurrent(member, rider) && trip.byTrain
                && (Trains.isCarriage(event.getEntityBeingMounted()) ? member.train != null
                : trip.isOnTheMove() && Trains.isSeat(event.getEntityBeingMounted()));
        if (!allowed) {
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
        if (trip != null && event.getEntity() instanceof Mob mob) {
            unleashFrom(level, trip, mob);
        }
        if (trip != null && trip.members.removeIf(m -> m.id.equals(event.getEntity().getUUID()))) {
            data.setDirty();
        }
    }

    // ------------------------------------------------------------------ stages

    private static void advance(ServerLevel level, TripSavedData data, Trip trip) {
        int today = today(level);
        if (today != trip.lastDay) {
            // /time set can move the clock backwards; only forward days count as travel
            int days = Math.max(0, today - trip.lastDay);
            trip.lastDay = today;
            if (trip.byTrain) {
                // Skipping several days at once mustn't skip the ride
                if (days > 0 && !waitForTrain(level, data, trip)) trip.progress++;
            } else {
                trip.progress += days;
            }
            data.setDirty();
        }
        Trip.Stage target = trip.stageAt(trip.progress);
        while (!trip.stage.isFinal() && trip.stage.ordinal() < target.ordinal()) {
            trip.stage = trip.nextStage();
            data.setDirty();
            enter(level, data, trip);
        }
    }

    /**
     * True if the trip should stay where it is for another day because not everyone has got across. Only asked
     * once the planned travel days are used up.
     */
    private static boolean waitForTrain(ServerLevel level, TripSavedData data, Trip trip) {
        boolean timeUp = trip.isOnTheMove() && trip.stageAt(trip.progress + 1) != trip.stage;
        long left = timeUp && Trains.available()
                ? trip.members.stream().filter(m -> !m.crossed).count() : 0L;
        if (left == 0L) {
            trip.delayed = 0;
            return false;
        }
        String who = left + (left == 1L ? " villager is" : " villagers are");
        if (trip.delayed >= TRAIN_PATIENCE_DAYS) {
            trip.delayed = 0;
            report(level, data, trip, who + " done waiting for a train and will make their own way.",
                    ChatFormatting.YELLOW);
            return false;
        }
        trip.delayed++;
        report(level, data, trip, who + " still waiting for a train or riding one. The trip is a day late.",
                ChatFormatting.YELLOW);
        return true;
    }

    /** One-off work when a trip reaches a new stage. */
    private static void enter(ServerLevel level, TripSavedData data, Trip trip) {
        switch (trip.stage) {
            case OUTBOUND -> {
                trip.startLeg();
                log(level, trip.originVillage, trip, "Set out for " + villageName(trip.destVillage) + ".");
            }
            case TRADING -> trade(level, data, trip);
            case RETURNING -> {
                trip.startLeg();
                log(level, trip.originVillage, trip, "Started home from " + villageName(trip.destVillage) + ".");
            }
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
        if (home == null) {
            return; // unreadable: retried from the server tick
        }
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

    private static boolean holdsUndelivered(Trip trip) {
        return trip.stage == Trip.Stage.FINISH_HOME
                && (!trip.cargo.isEmpty() || !trip.bought.isEmpty() || trip.purse > 0L);
    }

    private static void settle(ServerLevel level, TripSavedData data, Trip trip) {
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        VillageEconomy home = saveData.getEconomy(trip.originVillage);
        VillageEconomy next = saveData.getEconomy(trip.destVillage);
        if (home != null && next != null) {
            for (Trip.Member member : trip.members) {
                ResourceLocation job = member.villager ? home.getJobAssignment(member.id) : null;
                if (job != null) {
                    if (!BuilderJobs.isBuilder(job)) {
                        next.setJobAssignment(member.id, job);
                    }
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

    // ------------------------------------------------------------------ position

    /**
     * Moves the party along its route. While members are in the world they set the pace; with everyone out
     * of sight it covers the rest of the distance evenly, so it arrives on time.
     */
    private static void updatePosition(ServerLevel level, TripSavedData data, Trip trip) {
        int endDay = trip.stage == Trip.Stage.OUTBOUND ? trip.travelDays + 1 : 2 * trip.travelDays + 2;
        long remaining = Math.max(0L,
                (endDay - trip.progress) * 24000L - Math.floorMod(level.getDayTime(), 24000L));

        boolean seen = false;
        for (Trip.Member member : trip.members) {
            if (member.stored) continue;
            Entity entity = level.getEntity(member.id);
            if (entity != null) {
                seen = true;
                trip.noteTravelled(entity.getX(), entity.getZ());
            }
        }
        if (!seen && trip.legRemaining > 0L && remaining < trip.legRemaining) {
            double length = trip.legLength();
            trip.travelled = length - (length - trip.travelled) * remaining / trip.legRemaining;
        }
        trip.legRemaining = remaining;
        data.setDirty();
    }

    /** The point on the route where the party currently is, at ground level once that chunk is loaded. */
    static BlockPos position(ServerLevel level, Trip trip) {
        List<BlockPos> path = trip.path();
        double total = Trip.pathLength(path);
        // At either end use the marked height rather than whatever roof is above it
        if (trip.travelled < ARRIVED_DISTANCE) return path.get(0);
        if (total - trip.travelled < ARRIVED_DISTANCE) return path.get(path.size() - 1);

        double start = 0.0;
        for (int i = 1; i < path.size(); i++) {
            BlockPos from = path.get(i - 1);
            BlockPos to = path.get(i);
            double length = Trip.flatDistance(from, to);
            if (length > 0.0 && trip.travelled <= start + length) {
                double into = trip.travelled - start;
                // Close to a waypoint use the waypoint itself, which keeps tunnels and bridges working
                if (i > 1 && into < 12.0 && !trip.foundPoints.contains(from)) return from;
                if (i < path.size() - 1 && length - into < 12.0 && !trip.foundPoints.contains(to)) return to;
                double part = into / length;
                int x = (int) Math.floor(from.getX() + (to.getX() - from.getX()) * part);
                int z = (int) Math.floor(from.getZ() + (to.getZ() - from.getZ()) * part);
                BlockPos probe = new BlockPos(x, from.getY(), z);
                if (!level.isLoaded(probe)) return probe;
                return new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
            }
            start += length;
        }
        return path.get(path.size() - 1);
    }

    /**
     * True when the point and the ground around it are being simulated. Requiring the margin stops members
     * from appearing right on the edge and dropping straight back out.
     */
    private static boolean isSimulated(ServerLevel level, BlockPos pos) {
        for (int dx = -16; dx <= 16; dx += 16) {
            for (int dz = -16; dz <= 16; dz += 16) {
                if (!isReady(level, pos.offset(dx, 0, dz))) return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ members

    private static void driveMembers(ServerLevel level, TripSavedData data, Trip trip, int tick) {
        // Villagers were added first, so each one is handled before the animals it leads
        for (Trip.Member member : new ArrayList<>(trip.members)) {
            Trip.Member holder = trip.usesLeads() ? trip.holderOf(member) : null;
            // While their villager is at the inn, animals are let off and wait by the marker
            if (holder != null && !isAtInn(level, trip, holder)) {
                driveLedAnimal(level, data, trip, member, holder, tick);
            } else {
                driveMember(level, data, trip, member, tick);
            }
        }
    }

    private static void driveMember(ServerLevel level, TripSavedData data, Trip trip, Trip.Member member, int tick) {
        if (TrainTravel.handles(trip, member)) {
            TrainTravel.drive(level, data, trip, member, tick);
            return;
        }
        BlockPos anchor = trip.anchor();
        Entity entity = level.getEntity(member.id);

        if (member.stored) {
            if (entity != null) {
                entity.discard(); // outdated copy
            } else if (tick % STAGE_CHECK_INTERVAL == 0 && !dropIfUnknown(data, trip, member)) {
                bringBack(level, data, trip, member, anchor);
            }
            return;
        }

        if (!(entity instanceof Mob mob) || !mob.isAlive()) {
            noteMissing(data, member);
            return;
        }
        member.missingTicks = 0;
        if (mob.isPassenger()) mob.stopRiding(); // e.g. still on a platform seat

        if (!member.villager) {
            Travellers.unleash(mob); // led animals are handled separately
        }
        boolean inn = trip.anchorIsInn();
        BlockPos target = anchor;
        boolean lastPoint = true;
        if (trip.isOnTheMove() && !trip.byTrain) {
            target = nextPoint(trip, member, mob);
            if (trip.foundPoints.contains(target) && level.isLoaded(target)) {
                target = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, target);
            }
            lastPoint = member.point == trip.path().size() - 1;
        }

        double distance = horizontalDistance(mob, anchor);
        boolean there = lastPoint && distance <= (inn ? INN_DISTANCE
                : trip.stage == Trip.Stage.TRADING || trip.stage.isFinal() ? ARRIVED_DISTANCE : GATHERED_DISTANCE);
        // Leaving the simulated area: carry on as data. Someone already in place can stay as they are
        if (!there && !level.isPositionEntityTicking(mob.blockPosition())) {
            store(level, data, trip, member, mob);
            return;
        }

        mob.setPortalCooldown();
        switch (trip.stage) {
            case PREPARING, OUTBOUND, RETURNING -> {
                if (!there) {
                    walk(level, member, mob, target, tick);
                } else if (inn) {
                    stayAtInn(level, trip, member, mob, anchor, tick);
                } else {
                    hold(mob);
                }
            }
            case TRADING -> {
                if (there && inn) {
                    stayAtInn(level, trip, member, mob, anchor, tick);
                } else if (there) {
                    hold(mob);
                } else {
                    store(level, data, trip, member, mob); // didn't make it in time
                    return;
                }
            }
            case FINISH_HOME, FINISH_DEST -> {
                if (there) {
                    arrive(level, trip, mob);
                    trip.members.remove(member);
                    data.setDirty();
                } else {
                    store(level, data, trip, member, mob);
                }
                return;
            }
        }
        if (tick % SNAPSHOT_INTERVAL == 0) {
            member.refresh(mob);
            data.setDirty();
        }
    }

    /** The path point this member should walk to now, moving on once they have passed it. */
    private static BlockPos nextPoint(Trip trip, Trip.Member member, Mob mob) {
        List<BlockPos> path = trip.path();
        int last = path.size() - 1;
        if (member.point < 1 || member.point > last) {
            member.point = trip.pointAfter(trip.travelled);
            member.nearest = Double.MAX_VALUE;
        }
        while (member.point < last && horizontalDistance(mob, path.get(member.point))
                <= (trip.foundPoints.contains(path.get(member.point)) ? FOUND_POINT_REACHED : WAYPOINT_REACHED)) {
            skipPoint(member);
        }
        BlockPos point = path.get(member.point);
        double distance = horizontalDistance(mob, point);
        if (distance < member.nearest - 1.0) {
            member.nearest = distance;
            member.stuckTicks = 0;
        } else if (++member.stuckTicks > STUCK_LIMIT && member.point < last
                && (trip.foundPoints.contains(point) || trip.roadPoints.contains(point))) {
            skipPoint(member); // e.g. a bridge that has been broken since
        }
        return path.get(member.point);
    }

    private static void skipPoint(Trip.Member member) {
        member.point++;
        member.waypoint = null;
        member.nearest = Double.MAX_VALUE;
        member.stuckTicks = 0;
    }

    private static boolean isAtInn(ServerLevel level, Trip trip, Trip.Member villager) {
        if (!trip.anchorIsInn()) return false;
        if (trip.stage == Trip.Stage.TRADING) return true;
        return !villager.stored && level.getEntity(villager.id) instanceof Mob mob
                && horizontalDistance(mob, trip.anchor()) <= INN_DISTANCE
                && (!trip.isOnTheMove() || villager.point == trip.path().size() - 1);
    }

    /** Villagers make themselves at home; animals wait near the marker. */
    private static void stayAtInn(ServerLevel level, Trip trip, Trip.Member member, Mob mob, BlockPos inn, int tick) {
        if (mob instanceof Villager villager) {
            InnRest.rest(level, trip, member, villager, inn, tick);
        } else if (horizontalDistance(mob, inn) > GATHERED_DISTANCE) {
            walk(level, member, mob, inn, tick);
        } else {
            hold(mob);
        }
    }

    /** Puts a stored member back where the current stage wants them, if that place allows it yet. */
    private static void bringBack(ServerLevel level, TripSavedData data, Trip trip, Trip.Member member, BlockPos anchor) {
        int index = trip.members.indexOf(member);
        member.point = -1;
        member.bed = null;
        member.stroll = null;
        if (trip.isOnTheMove() && !trip.byTrain) {
            BlockPos here = position(level, trip);
            if (isSimulated(level, here)) {
                place(level, member, here, index);
                data.setDirty();
            }
            return;
        }
        boolean finishing = trip.stage.isFinal();
        if (finishing) {
            // The trip can't end without them, so load the spot
            ChunkPos chunk = new ChunkPos(anchor);
            level.getChunkSource().addRegionTicket(ARRIVAL_TICKET, chunk, 2, chunk);
        }
        if (isReady(level, anchor)) {
            Mob placed = place(level, member, anchor, index);
            data.setDirty();
            if (placed != null && finishing) {
                arrive(level, trip, placed);
                trip.members.remove(member);
            }
        }
    }

    /** A pack animal on a lead goes wherever its villager is, in the world or out of it. */
    private static void driveLedAnimal(ServerLevel level, TripSavedData data, Trip trip, Trip.Member member,
                                       Trip.Member holder, int tick) {
        Entity entity = level.getEntity(member.id);

        if (member.stored) {
            if (entity != null) {
                entity.discard(); // outdated copy
            } else if (tick % STAGE_CHECK_INTERVAL == 0 && !holder.stored
                    && level.getEntity(holder.id) instanceof Mob lead
                    && level.isPositionEntityTicking(lead.blockPosition())
                    && !dropIfUnknown(data, trip, member)) {
                place(level, member, lead.blockPosition(), 0);
                data.setDirty();
            }
            return;
        }

        if (!(entity instanceof Mob animal) || !animal.isAlive()) {
            noteMissing(data, member);
            return;
        }
        member.missingTicks = 0;

        if (holder.stored) {
            store(level, data, trip, member, animal);
            return;
        }
        if (!(level.getEntity(holder.id) instanceof Mob lead)) return; // not loaded yet

        double gap = animal.distanceTo(lead);
        if (gap > (animal.getLeashHolder() == lead ? LEAD_LIMIT : LEAD_FETCH_LIMIT)) {
            animal.teleportTo(lead.getX(), lead.getY(), lead.getZ());
            gap = 0.0;
        }
        animal.setPortalCooldown();
        if (animal.getLeashHolder() != lead && gap <= LEAD_ATTACH) {
            animal.setLeashedTo(lead, true);
        }
        if (gap > LEAD_SLACK) {
            if (animal.isNoAi()) animal.setNoAi(false);
            if (tick % WAYPOINT_INTERVAL == 0) animal.getNavigation().moveTo(lead, 1.2);
        } else if (lead.isNoAi()) {
            hold(animal);
        } else if (animal.isNoAi()) {
            animal.setNoAi(false);
        }
        if (tick % SNAPSHOT_INTERVAL == 0) {
            member.refresh(animal);
            data.setDirty();
        }
    }

    static void noteMissing(TripSavedData data, Trip.Member member) {
        if (++member.missingTicks > MISSING_LIMIT) {
            // Unloaded before we could store it: fall back on the last snapshot
            member.stored = true;
            member.generation++;
            member.missingTicks = 0;
            data.setDirty();
        }
    }

    /** E.g. the mod that added this animal was removed; the trip mustn't stay open for ever. */
    static boolean dropIfUnknown(TripSavedData data, Trip trip, Trip.Member member) {
        if (EntityType.by(member.snapshot).isPresent()) return false;
        EmeraldTycoonMain.LOGGER.warn("Dropping traveller {} ({}): unknown entity", member.name, member.id);
        trip.members.remove(member);
        data.setDirty();
        return true;
    }

    /** Takes the leads off any animals this villager is holding. */
    private static void unleashFrom(ServerLevel level, Trip trip, Mob holder) {
        for (Trip.Member member : trip.members) {
            if (!member.villager && level.getEntity(member.id) instanceof Mob animal
                    && animal.getLeashHolder() == holder) {
                Travellers.unleash(animal);
            }
        }
    }

    private static void arrive(ServerLevel level, Trip trip, Mob mob) {
        unleashFrom(level, trip, mob);
        if (trip.stage == Trip.Stage.FINISH_DEST && mob instanceof Villager villager) {
            Travellers.forgetHome(villager); // anything claimed along the way
        } else if (trip.type == Trip.Type.CARAVAN && mob instanceof Villager villager) {
            // Give back anything picked up while staying over there
            Travellers.forgetVisit(villager, trip.destMarket, trip.originMarket,
                    EmeraldTycoonConfig.CENSUS_RADIUS.get());
        }
        Travellers.release(mob);
    }

    static void walk(ServerLevel level, Trip.Member member, Mob mob, BlockPos anchor, int tick) {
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
    static void hold(Mob mob) {
        if (mob.isNoAi() || !(mob.onGround() || mob.isInWater())) return;
        mob.getNavigation().stop();
        if (mob instanceof Villager villager) {
            villager.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        }
        mob.setDeltaMovement(Vec3.ZERO);
        mob.setNoAi(true);
    }

    static void store(ServerLevel level, TripSavedData data, Trip trip, Trip.Member member, Mob mob) {
        if (mob.isSleeping()) mob.stopSleeping();
        mob.stopRiding();
        mob.ejectPassengers();
        // Leads must come off first: a lead whose holder vanishes drops as an item
        unleashFrom(level, trip, mob);
        Travellers.unleash(mob);
        if (trip.isOnTheMove() && !trip.byTrain) {
            trip.noteTravelled(mob.getX(), mob.getZ());
        }
        if (member.refresh(mob)) {
            member.stored = true;
            member.generation++;
            member.waypoint = null;
            mob.discard();
            data.setDirty();
        }
    }

    /** Puts a stored member back into the world next to the anchor. */
    static Mob place(ServerLevel level, Trip.Member member, BlockPos anchor, int index) {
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
    static BlockPos findSpot(ServerLevel level, Mob mob, BlockPos anchor, int index) {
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

    static boolean isReady(ServerLevel level, BlockPos pos) {
        return level.areEntitiesLoaded(new ChunkPos(pos).toLong()) && level.isPositionEntityTicking(pos);
    }

    static double horizontalDistance(Entity entity, BlockPos pos) {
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
