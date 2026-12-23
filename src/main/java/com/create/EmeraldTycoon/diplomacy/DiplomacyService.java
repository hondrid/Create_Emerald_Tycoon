package com.create.EmeraldTycoon.diplomacy;

import com.create.EmeraldTycoon.block.entity.GeneralMarketBlockEntity;
import com.create.EmeraldTycoon.config.EmeraldTycoonConfig;
import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.ItemKey;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.create.EmeraldTycoon.economy.VillageMarketUpdater;
import com.create.EmeraldTycoon.economy.VillagerRoster;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import com.create.EmeraldTycoon.menu.DiplomacyMenu;
import com.create.EmeraldTycoon.network.DiplomacyActionPayload;
import com.create.EmeraldTycoon.network.DiplomacySendPayload;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.Animal;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.AutoRoute;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.Candidate;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.Destination;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.Rail;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.StockLine;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.TrainOption;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.TripLine;
import com.create.EmeraldTycoon.network.DiplomacySyncPayload.Waypoint;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.horse.AbstractChestedHorse;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Server side of the Diplomacy screen: what can be sent where, and checking and starting an order. */
public final class DiplomacyService {
    /** Emerald fragments in one emerald. */
    public static final long FRAGMENTS_PER_EMERALD = 9L;
    private static final int MAX_WANTED_PER_LINE = 4096;

    private DiplomacyService() {}

    private record Found(UUID villageId, BlockPos market, VillageEconomy economy, int distance, int travelDays) {}

    // ------------------------------------------------------------------ screen data

    public static void sync(ServerPlayer player, DiplomacyMenu menu, UUID shopVillage, String status, boolean departed) {
        ServerLevel level = player.serverLevel();
        menu.setStatus(status);
        VillageEconomy home = economyOf(level, menu.getMarketPos());
        if (home == null) {
            PacketDistributor.sendToPlayer(player, new DiplomacySyncPayload("No linked village", 0L,
                    EmeraldTycoonConfig.CARAVAN_MIN_VILLAGERS.get(), List.of(), List.of(), List.of(), List.of(),
                    shopVillage, List.of(), List.of(), List.of(), "No linked village within range.", departed,
                    menu.getMarketPos(), false, EmeraldTycoonConfig.CARAVAN_BLOCKS_PER_DAY.get(), List.of(), false, "",
                    AutoRoute.NONE));
            return;
        }
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        TripSavedData trips = TripSavedData.get(level);
        Markers markers = Markers.get(level);
        BlockPos homeStop = stopFor(level, markers, menu.getMarketPos());
        Map<BlockPos, String> known = markers.waypoints(level);
        List<Waypoint> waypoints = new ArrayList<>();
        known.forEach((pos, name) -> waypoints.add(new Waypoint(pos, name)));
        waypoints.sort(Comparator.comparingDouble((Waypoint w) -> Trip.flatDistance(homeStop, w.pos())));

        List<Trains.Station> stations = Trains.stations();
        List<Trains.Station> homeStations = stationsNear(stations, menu.getBlockPos(), null);
        Trains.Station homeStation = homeStations.isEmpty() ? null : homeStations.get(0);
        if (Trains.available()) {
            markers.setStation(home.getVillageId(), homeStation != null ? homeStation.pos() : null);
        }

        List<Destination> destinations = new ArrayList<>();
        List<StockLine> shopStock = List.of();
        AutoRoute autoRoute = AutoRoute.NONE;
        for (Found found : destinations(level, menu.getMarketPos(), home.getVillageId())) {
            VillageEconomy there = found.economy();
            VillageEconomySaveData.MarketInfo info = saveData.getMarketInfo(found.market());
            ResourceLocation biome = level.getBiome(found.market()).unwrapKey()
                    .map(key -> key.location())
                    .orElse(ResourceLocation.withDefaultNamespace("plains"));
            destinations.add(new Destination(found.villageId(), TravelManager.villageName(found.villageId()), biome,
                    there.getComfortMultiplier(), there.getMoodState().name(), there.getVillagerCount(),
                    there.getBedCount(), info != null ? info.transportAnimals() : 0,
                    found.distance(), found.travelDays(), stopFor(level, markers, found.market()),
                    markers.innFor(level, found.market()) != null,
                    markers.lastRoute(home.getVillageId(), found.villageId()).stream()
                            .filter(stop -> known.containsKey(stop) || Trip.isPin(stop)).toList(),
                    railTo(stations, homeStations, markers, found)));
            if (found.villageId().equals(shopVillage)) {
                shopStock = stockOf(there);
                BlockPos farStop = stopFor(level, markers, found.market());
                MapArea area = MapArea.between(homeStop, farStop);
                menu.setMapArea(area);
                if (menu.wantsAutoRoute() && stopsProblem(menu.getRouteStops(), known, area).isEmpty()) {
                    RoutePlanner.Plan plan = RoutePlanner.ask(player.getUUID(), level, new RoutePlanner.Request(
                            homeStop, farStop, menu.getRouteStops()));
                    autoRoute = new AutoRoute(found.villageId(), menu.getRouteStops(), plan != null,
                            plan != null ? plan.length() : 0, plan != null ? plan.water() : 0,
                            plan != null ? plan.road() : 0,
                            plan != null ? plan.points() : List.of());
                }
            }
        }

        List<Candidate> villagers = new ArrayList<>();
        for (Villager villager : VillagerRoster.nearby(level, menu.getMarketPos())) {
            villagers.add(new Candidate(villager.getUUID(), VillagerRoster.ensureNamed(villager),
                    BuiltInRegistries.VILLAGER_PROFESSION.getKey(villager.getVillagerData().getProfession()),
                    villager.getVillagerData().getLevel()));
        }
        villagers.sort(Comparator.comparing((Candidate c) -> c.profession().toString()).thenComparing(Candidate::name));

        List<Animal> animals = new ArrayList<>();
        for (AbstractHorse animal : Travellers.transportAnimals(level, menu.getMarketPos())) {
            animals.add(new Animal(animal.getUUID(), animal.getDisplayName().getString(),
                    animal instanceof AbstractChestedHorse chested && chested.hasChest(),
                    (int) Math.sqrt(animal.blockPosition().distSqr(menu.getMarketPos())),
                    Travellers.unavailableReason(animal)));
        }
        animals.sort(Comparator.comparingInt(Animal::distance));

        List<TripLine> lines = new ArrayList<>();
        for (Trip trip : trips.trips()) {
            if (!trip.originVillage.equals(home.getVillageId())) continue;
            int people = (int) trip.members.stream().filter(m -> m.villager).count();
            int total = Trip.totalDays(trip.type, trip.travelDays);
            String where = "";
            if (trip.isOnTheMove() && trip.byTrain) {
                long riding = trip.members.stream().filter(m -> m.train != null).count();
                long across = trip.members.stream().filter(m -> m.crossed).count();
                BlockPos at = trip.boardingStation();
                where = (people - riding - across) + " waiting at the station (x " + at.getX() + ", z " + at.getZ()
                        + "), " + riding + " on a train, " + across + " across";
            } else if (trip.isOnTheMove()) {
                BlockPos at = TravelManager.position(level, trip);
                where = "Currently around x " + at.getX() + ", z " + at.getZ();
            }
            lines.add(new TripLine(trip.id, trip.type == Trip.Type.CARAVAN,
                    TravelManager.villageName(trip.destVillage), trip.stage.label(),
                    Math.min(trip.progress + 1, total), total, people, trip.members.size() - people,
                    trip.stage == Trip.Stage.PREPARING, where));
        }

        List<String> reports = new ArrayList<>();
        for (TripSavedData.Report report : trips.reportsFor(home.getVillageId())) {
            reports.add("Day " + report.day() + ": " + report.text());
        }

        PacketDistributor.sendToPlayer(player, new DiplomacySyncPayload(
                TravelManager.villageName(home.getVillageId()), home.getEmeraldFragments(),
                EmeraldTycoonConfig.CARAVAN_MIN_VILLAGERS.get(), destinations, villagers, animals, stockOf(home),
                shopVillage, shopStock, lines, reports, status, departed, homeStop, !homeStop.equals(menu.getMarketPos()),
                EmeraldTycoonConfig.CARAVAN_BLOCKS_PER_DAY.get(), waypoints, Trains.available(),
                homeStation != null ? homeStation.name() : "", autoRoute));
    }

    // ------------------------------------------------------------------ orders

    public static void send(ServerPlayer player, DiplomacyMenu menu, DiplomacySendPayload order) {
        String problem = start(player, menu, order);
        if (problem == null) {
            sync(player, menu, order.destination(),
                    (order.caravan() ? "Caravan" : "Migration") + " is getting ready. It leaves at sunrise.", true);
        } else {
            sync(player, menu, order.destination(), problem, false);
        }
    }

    public static void cancel(ServerPlayer player, DiplomacyMenu menu, UUID tripId) {
        ServerLevel level = player.serverLevel();
        TripSavedData trips = TripSavedData.get(level);
        Trip trip = trips.trip(tripId);
        VillageEconomy home = economyOf(level, menu.getMarketPos());
        String status = "That trip has already left.";
        if (trip != null && home != null && trip.originVillage.equals(home.getVillageId())
                && trip.stage == Trip.Stage.PREPARING) {
            TravelManager.cancel(level, trips, trip);
            status = "Trip called off.";
        }
        sync(player, menu, new UUID(0L, 0L), status, false);
    }

    /** Checks everything before anything is taken. Returns why it can't be done, or null once started. */
    @Nullable
    private static String start(ServerPlayer player, DiplomacyMenu menu, DiplomacySendPayload order) {
        ServerLevel level = player.serverLevel();
        BlockPos market = menu.getMarketPos();
        VillageEconomy home = economyOf(level, market);
        if (home == null) return "No linked village within range.";

        Found target = null;
        for (Found found : destinations(level, market, home.getVillageId())) {
            if (found.villageId().equals(order.destination())) target = found;
        }
        if (target == null) return "That village can't be reached any more.";

        List<Villager> present = VillagerRoster.nearby(level, market);
        List<Mob> party = new ArrayList<>();
        for (UUID id : order.villagers().stream().distinct().toList()) {
            Villager villager = present.stream().filter(v -> v.getUUID().equals(id)).findFirst().orElse(null);
            if (villager == null) return "A chosen villager is no longer here.";
            if (villager.getTradingPlayer() != null) return "A chosen villager is busy trading.";
            party.add(villager);
        }
        int people = party.size();
        int minimum = order.caravan() ? EmeraldTycoonConfig.CARAVAN_MIN_VILLAGERS.get() : 1;
        if (people < minimum) return "Choose at least " + minimum + (minimum == 1 ? " villager." : " villagers.");
        // A village left empty is deleted along with its bank and stock
        if (people >= present.size()) return "Someone has to stay behind.";

        if (order.byTrain() && !order.animals().isEmpty()) return "Trains only carry villagers.";
        List<AbstractHorse> available = Travellers.transportAnimals(level, market);
        for (UUID id : order.animals().stream().distinct().toList()) {
            AbstractHorse animal = available.stream().filter(a -> a.getUUID().equals(id)).findFirst().orElse(null);
            if (animal == null || !Travellers.unavailableReason(animal).isEmpty()) {
                return "A chosen animal can't be taken any more.";
            }
            party.add(animal);
        }
        if (!order.byTrain() && party.size() == people) return "Choose at least one horse, mule or other pack animal.";

        // Cargo and money only matter for caravans
        Map<ItemKey, Integer> cargo = new LinkedHashMap<>();
        List<Trip.Goods> wants = new ArrayList<>();
        long purse = 0L;
        if (order.caravan()) {
            for (StockLine line : order.cargo()) {
                if (!line.stack().isEmpty() && line.count() > 0) {
                    cargo.merge(ItemKey.of(line.stack()), line.count(), Integer::sum);
                }
            }
            for (Map.Entry<ItemKey, Integer> entry : cargo.entrySet()) {
                if (entry.getValue() < 0 || home.getStackCount(entry.getKey().toStack(1)) < entry.getValue()) {
                    return "The village no longer has all of those goods.";
                }
            }
            purse = Math.max(0, order.emeralds()) * FRAGMENTS_PER_EMERALD;
            if (purse > home.getEmeraldFragments()) return "The village bank can't cover that many emeralds.";
            if (cargo.isEmpty() && purse == 0L) return "Send some goods or emeralds to trade with.";
            for (StockLine line : order.wants()) {
                ItemStack filter = ItemData.filterGhost(line.stack());
                if (!filter.isEmpty() && line.count() > 0) {
                    Trip.Goods.merge(wants, filter, Math.min(line.count(), MAX_WANTED_PER_LINE));
                }
            }
        }

        Markers markers = Markers.get(level);
        Link link = null;
        if (order.byTrain()) {
            List<Trains.Station> stations = Trains.stations();
            link = link(stations, stationsNear(stations, menu.getBlockPos(), null), markers, target);
            if (!link.problem().isEmpty()) return link.problem();
            if (!order.train().equals(DiplomacyActionPayload.NONE)
                    && link.trains().stream().noneMatch(t -> t.id().equals(order.train()))) {
                return "That train no longer runs between these stations.";
            }
        }
        List<BlockPos> route = order.byTrain() ? List.of() : order.route().stream().distinct().toList();
        BlockPos originStop = stopFor(level, markers, market);
        BlockPos destStop = stopFor(level, markers, target.market());
        String stopsProblem = stopsProblem(route, markers.waypoints(level), MapArea.between(originStop, destStop));
        if (!stopsProblem.isEmpty()) return stopsProblem;
        RoutePlanner.Plan plan = null;
        if (order.autoRoute() && !order.byTrain()) {
            plan = RoutePlanner.ask(player.getUUID(), level, new RoutePlanner.Request(originStop, destStop, route));
            if (plan == null) return "The route is still being worked out. Try again in a moment.";
        }
        List<BlockPos> path = new ArrayList<>();
        path.add(originStop);
        path.addAll(plan != null ? plan.points() : route);
        path.add(destStop);
        int travelDays = link != null ? link.days() : travelDays(Trip.pathLength(path));

        // Everything checks out: take the goods and the people
        UUID tripId = UUID.randomUUID();
        Trip trip = new Trip(tripId, order.caravan() ? Trip.Type.CARAVAN : Trip.Type.MIGRATION,
                player.getUUID(), home.getVillageId(), target.villageId(), market, target.market(),
                travelDays, TravelManager.today(level));
        trip.originStop = originStop;
        trip.destStop = destStop;
        if (link != null) {
            trip.byTrain = true;
            trip.trainId = order.train().equals(DiplomacyActionPayload.NONE) ? null : order.train();
            trip.originStation = link.from().pos();
            trip.destStation = link.to().pos();
        } else {
            if (plan != null) {
                trip.foundPoints.addAll(plan.found());
                trip.roadPoints.addAll(plan.roads());
            }
            for (BlockPos point : plan != null ? plan.points() : route) {
                if (Trip.isPin(point)) {
                    // Nobody has stood there, so like other found points its height is looked up on the way
                    point = point.atY(originStop.getY());
                    trip.foundPoints.add(point);
                }
                trip.route.add(point);
            }
            markers.setLastRoute(home.getVillageId(), target.villageId(), route);
        }
        cargo.forEach((key, count) -> {
            ItemStack stack = key.toStack(1);
            if (home.removeStack(stack, count)) {
                Trip.Goods.merge(trip.cargo, stack, count);
            }
        });
        if (home.removeEmeraldFragments(purse)) {
            trip.purse = purse;
        }
        trip.wants.addAll(wants);

        TripSavedData trips = TripSavedData.get(level);
        trips.add(trip);
        for (Mob mob : party) {
            boolean villager = mob instanceof Villager;
            String name = villager ? VillagerRoster.ensureNamed((Villager) mob) : mob.getDisplayName().getString();
            Travellers.enlist(mob, tripId);
            if (!order.caravan() && mob instanceof Villager moving) {
                Travellers.forgetHome(moving);
            }
            Trip.Member member = new Trip.Member(mob.getUUID(), villager, name);
            member.refresh(mob);
            trip.members.add(member);
        }
        trips.setDirty();

        TravelManager.log(level, home.getVillageId(), trip, "Started packing for "
                + (order.caravan() ? "a trading trip to " : "a move to ")
                + TravelManager.villageName(target.villageId()) + ".");
        VillageMarketUpdater.refreshComfortAndMood(level, home);
        VillageEconomySaveData.get(level).markEconomyDirty();
        EconomyDatabaseManager.syncVillageToDatabase(home);
        return null;
    }

    // ------------------------------------------------------------------ helpers

    @Nullable
    private static VillageEconomy economyOf(ServerLevel level, BlockPos market) {
        if (!level.isLoaded(market) || !(level.getBlockEntity(market) instanceof GeneralMarketBlockEntity marketBE)) {
            return null;
        }
        return marketBE.syncAndGetEconomy(level);
    }

    /** Why a trip can't be sent past these stops, or an empty string. */
    private static String stopsProblem(List<BlockPos> stops, Map<BlockPos, String> waypoints, MapArea area) {
        for (BlockPos stop : stops) {
            if (Trip.isPin(stop)) {
                if (!area.contains(stop.getX(), stop.getZ())) return "A map pin is too far out of the way.";
            } else if (!waypoints.containsKey(stop)) {
                return "A chosen waypoint has been removed.";
            }
        }
        return "";
    }

    /** Where travellers wait in a village: its inn, or else the market itself. */
    private static BlockPos stopFor(ServerLevel level, Markers markers, BlockPos market) {
        BlockPos inn = markers.innFor(level, market);
        return inn != null ? inn : market.immutable();
    }

    // ------------------------------------------------------------------ trains

    /** The stations a train trip would use and the trains between them. {@code problem} is empty if it can be made. */
    private record Link(@Nullable Trains.Station from, @Nullable Trains.Station to, List<Trains.Service> trains,
                        String problem) {
        /** Track between the stations, or 0 if the trip can't be made. */
        int distance() {
            return problem.isEmpty() ? (int) Math.ceil(Trains.trackDistance(from, to)) : 0;
        }

        /** One day for anything up to the configured distance, then rounded up to whole days. */
        int days() {
            return Math.max(1, (int) Math.ceil(distance() / (double) EmeraldTycoonConfig.TRAIN_BLOCKS_PER_DAY.get()));
        }
    }

    /** Stations belonging to a village, nearest first, with {@code preferred} in front if it still exists. */
    private static List<Trains.Station> stationsNear(List<Trains.Station> stations, BlockPos center,
                                                     @Nullable BlockPos preferred) {
        double radius = EmeraldTycoonConfig.CENSUS_RADIUS.get();
        List<Trains.Station> out = new ArrayList<>();
        for (Trains.Station station : stations) {
            if (Trip.flatDistance(station.pos(), center) <= radius || station.pos().equals(preferred)) {
                out.add(station);
            }
        }
        out.sort(Comparator.comparingDouble((Trains.Station s) ->
                s.pos().equals(preferred) ? -1.0 : Trip.flatDistance(s.pos(), center)));
        return out;
    }

    private static Link link(List<Trains.Station> stations, List<Trains.Station> homeStations, Markers markers,
                             Found target) {
        if (!Trains.available()) return new Link(null, null, List.of(), "Trains need the Create mod.");
        List<Trains.Station> there = stationsNear(stations, target.market(), markers.station(target.villageId()));
        if (homeStations.isEmpty()) {
            return new Link(null, null, List.of(), "No train station near this Diplomacy Block.");
        }
        if (there.isEmpty()) {
            return new Link(homeStations.get(0), null, List.of(), "That village has no train station.");
        }
        Link joined = null;
        for (Trains.Station from : homeStations) {
            for (Trains.Station to : there) {
                if (!from.network().equals(to.network())) continue;
                List<Trains.Service> trains = Trains.services(from.pos(), to.pos());
                if (!trains.isEmpty()) return new Link(from, to, trains, "");
                if (joined == null) {
                    joined = new Link(from, to, trains, "No scheduled train with seats stops at both stations.");
                }
            }
        }
        return joined != null ? joined : new Link(homeStations.get(0), there.get(0), List.of(),
                "The two stations aren't joined by track.");
    }

    private static Rail railTo(List<Trains.Station> stations, List<Trains.Station> homeStations, Markers markers,
                               Found target) {
        Link link = link(stations, homeStations, markers, target);
        return new Rail(link.from() != null ? link.from().name() : "", link.to() != null ? link.to().name() : "",
                link.problem(), link.trains().stream()
                .map(t -> new TrainOption(t.id(), t.name(), t.seats(), t.free())).toList(),
                link.distance(), link.days());
    }

    private static int travelDays(double distance) {
        return Math.max(1, (int) Math.ceil(distance / EmeraldTycoonConfig.CARAVAN_BLOCKS_PER_DAY.get()));
    }

    /** Every other village with a General Market, nearest first. */
    private static List<Found> destinations(ServerLevel level, BlockPos from, UUID origin) {
        VillageEconomySaveData saveData = VillageEconomySaveData.get(level);
        Map<UUID, Found> found = new LinkedHashMap<>();
        for (BlockPos market : new ArrayList<>(saveData.getMarketPositions())) {
            if (level.isLoaded(market) && !(level.getBlockEntity(market) instanceof GeneralMarketBlockEntity)) {
                continue;
            }
            UUID villageId = villageOf(saveData, market);
            if (villageId == null || villageId.equals(origin)) continue;
            VillageEconomy economy = saveData.getEconomy(villageId);
            if (economy == null) continue;

            double dx = market.getX() - from.getX();
            double dz = market.getZ() - from.getZ();
            int distance = (int) Math.sqrt(dx * dx + dz * dz);
            int days = travelDays(distance);
            Found previous = found.get(villageId);
            if (previous == null || distance < previous.distance()) {
                found.put(villageId, new Found(villageId, market.immutable(), economy, distance, days));
            }
        }
        List<Found> out = new ArrayList<>(found.values());
        out.sort(Comparator.comparingInt(Found::distance));
        return out;
    }

    @Nullable
    private static UUID villageOf(VillageEconomySaveData saveData, BlockPos market) {
        VillageEconomySaveData.MarketInfo info = saveData.getMarketInfo(market);
        if (info != null) return info.villageId();
        // Not visited since this data was added: take the nearest bell the way the market itself would
        double limit = EmeraldTycoonConfig.MARKET_LINK_RADIUS.get();
        double best = limit * limit * 2.0;
        UUID id = null;
        for (Map.Entry<BlockPos, UUID> bell : saveData.getBellMappings().entrySet()) {
            double distance = bell.getKey().distSqr(market);
            if (distance <= best) {
                best = distance;
                id = bell.getValue();
            }
        }
        return id;
    }

    private static List<StockLine> stockOf(VillageEconomy economy) {
        List<StockLine> out = new ArrayList<>();
        economy.getAllItemStock().forEach((id, count) -> {
            Item item = BuiltInRegistries.ITEM.get(id);
            ItemStack stack = new ItemStack(item);
            if (!stack.isEmpty() && count > 0) out.add(new StockLine(stack, count));
        });
        out.sort(Comparator.comparing(line -> BuiltInRegistries.ITEM.getKey(line.stack().getItem()).toString()));
        economy.getVariantStock().forEach((key, count) -> {
            if (count > 0) out.add(new StockLine(key.toStack(1), count));
        });
        return out;
    }
}
