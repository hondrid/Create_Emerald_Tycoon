package com.create.EmeraldTycoon.diplomacy;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** One caravan or migration, from the order until everyone is settled again. */
public final class Trip {

    public enum Type { CARAVAN, MIGRATION }

    public enum Stage {
        PREPARING("getting ready"),
        OUTBOUND("on the way there"),
        TRADING("trading"),
        RETURNING("on the way home"),
        FINISH_HOME("arriving home"),
        FINISH_DEST("settling in");

        private final String label;

        Stage(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public boolean isFinal() {
            return this == FINISH_HOME || this == FINISH_DEST;
        }
    }

    /** A villager or pack animal on the trip. */
    public static final class Member {
        final UUID id;
        final boolean villager;
        final String name;
        /** Full entity data, used to bring the member back when it isn't in the world. */
        CompoundTag snapshot = new CompoundTag();
        /** True while the member exists only as data. */
        boolean stored = false;
        /** Bumped on every store, so an outdated copy left in an unloaded chunk is thrown away. */
        int generation = 0;
        /** The train they are on, if any. The train then holds their data while it is unloaded. */
        @Nullable
        UUID train;
        /** True once they have got off at the far station on the current leg. */
        boolean crossed = false;

        // not saved
        int missingTicks = 0;
        @Nullable
        BlockPos waypoint;
        /** Index in the leg's path of the point being walked to; -1 to work it out from the party's position. */
        int point = -1;
        /** The nearest they have been to that point, and how long ago they last got nearer. */
        double nearest = Double.MAX_VALUE;
        int stuckTicks = 0;
        @Nullable
        BlockPos bed;
        int bedTicks = 0;
        @Nullable
        BlockPos stroll;
        /** The platform seat being walked to. */
        @Nullable
        BlockPos seat;
        int seatTicks = 0;

        Member(UUID id, boolean villager, String name) {
            this.id = id;
            this.villager = villager;
            this.name = name;
        }

        /** Copies the live entity's data into this record. False if it can't be saved right now. */
        boolean refresh(Entity entity) {
            CompoundTag tag = new CompoundTag();
            // save() refuses anyone who is riding, which includes sitting on a train or platform seat
            if (!entity.saveAsPassenger(tag)) return false;
            tag.remove("leash"); // leads are put back by the trip; a saved one could drop as an item
            tag.remove("SleepingX"); // whoever is restored somewhere else starts out awake
            tag.remove("SleepingY");
            tag.remove("SleepingZ");
            snapshot = tag;
            return true;
        }
    }

    /** An item (with its data) and how many of it. */
    public static final class Goods {
        final ItemStack stack;
        int count;

        public Goods(ItemStack stack, int count) {
            this.stack = stack.copyWithCount(1);
            this.count = count;
        }

        public ItemStack stack() {
            return stack.copy();
        }

        public int count() {
            return count;
        }

        static void merge(List<Goods> list, ItemStack stack, int count) {
            if (stack.isEmpty() || count <= 0) return;
            for (Goods goods : list) {
                if (ItemStack.isSameItemSameComponents(goods.stack, stack)) {
                    goods.count += count;
                    return;
                }
            }
            list.add(new Goods(stack, count));
        }
    }

    final UUID id;
    final Type type;
    final UUID owner;
    final UUID originVillage;
    final UUID destVillage;
    final BlockPos originMarket;
    final BlockPos destMarket;
    final int travelDays;

    /** Days passed since the order was given. */
    int progress = 0;
    int lastDay;
    Stage stage = Stage.PREPARING;
    /** Emerald fragments the caravan is carrying. */
    long purse = 0L;
    /** Blocks covered along the current leg, so members can reappear where the party would be. */
    double travelled = 0.0;
    /** Day-time ticks left in the leg when {@link #travelled} was last updated; -1 before the first update. */
    long legRemaining = -1L;
    /** Where travellers gather and rest at home and abroad: the village's inn, or else its market. */
    BlockPos originStop;
    BlockPos destStop;
    /** Waypoints in the order they are passed on the way there. */
    final List<BlockPos> route = new ArrayList<>();
    /** Route points in open country that were worked out rather than placed. Their height is only a guess. */
    final Set<BlockPos> foundPoints = new HashSet<>();
    /** Route points that follow a road or bridge. Nobody asked for these exact spots, so they can be skipped. */
    final Set<BlockPos> roadPoints = new HashSet<>();

    /** Villagers only, riding between two stations instead of walking. */
    boolean byTrain = false;
    /** The train to take, or null for any that runs between the stations. */
    @Nullable
    UUID trainId;
    BlockPos originStation = BlockPos.ZERO;
    BlockPos destStation = BlockPos.ZERO;
    /** Days spent waiting on the current leg because not everyone had got across yet. */
    int delayed = 0;

    final List<Member> members = new ArrayList<>();
    final List<Goods> cargo = new ArrayList<>();
    final List<Goods> wants = new ArrayList<>();
    final List<Goods> bought = new ArrayList<>();

    Trip(UUID id, Type type, UUID owner, UUID originVillage, UUID destVillage,
         BlockPos originMarket, BlockPos destMarket, int travelDays, int today) {
        this.id = id;
        this.type = type;
        this.owner = owner;
        this.originVillage = originVillage;
        this.destVillage = destVillage;
        this.originMarket = originMarket.immutable();
        this.destMarket = destMarket.immutable();
        this.originStop = this.originMarket;
        this.destStop = this.destMarket;
        this.travelDays = travelDays;
        this.lastDay = today;
    }

    /** Total days until the trip is over: one day of preparation, the travel, and the arrival day. */
    public static int totalDays(Type type, int travelDays) {
        return type == Type.CARAVAN ? 2 * travelDays + 2 : travelDays + 1;
    }

    /** Which stage the trip should be in after {@code progress} days. */
    Stage stageAt(int progress) {
        if (progress <= 0) return Stage.PREPARING;
        if (progress <= travelDays) return Stage.OUTBOUND;
        if (type == Type.MIGRATION) return Stage.FINISH_DEST;
        if (progress == travelDays + 1) return Stage.TRADING;
        if (progress <= 2 * travelDays + 1) return Stage.RETURNING;
        return Stage.FINISH_HOME;
    }

    Stage nextStage() {
        return switch (stage) {
            case PREPARING -> Stage.OUTBOUND;
            case OUTBOUND -> type == Type.MIGRATION ? Stage.FINISH_DEST : Stage.TRADING;
            case TRADING -> Stage.RETURNING;
            case RETURNING -> Stage.FINISH_HOME;
            default -> stage;
        };
    }

    /** Where the members are heading, or waiting, in the current stage. */
    BlockPos anchor() {
        if (stage == Stage.PREPARING) return originStop;
        if (stage == Stage.RETURNING) return originMarket;
        // A trip called off before leaving is wrapped up where the party was waiting
        if (stage == Stage.FINISH_HOME) return progress <= 0 ? originStop : originMarket;
        return destStop;
    }

    /** True when {@link #anchor()} is an inn that travellers should settle in at. */
    boolean anchorIsInn() {
        if (stage == Stage.PREPARING) return !originStop.equals(originMarket);
        return (stage == Stage.OUTBOUND || stage == Stage.TRADING) && !destStop.equals(destMarket);
    }

    // ------------------------------------------------------------------ the route

    boolean isOnTheMove() {
        return stage == Stage.OUTBOUND || stage == Stage.RETURNING;
    }

    void startLeg() {
        travelled = 0.0;
        legRemaining = -1L;
        for (Member member : members) {
            member.point = -1;
            member.bed = null;
            member.stroll = null;
            member.seat = null;
            member.crossed = false;
        }
    }

    BlockPos boardingStation() {
        return stage == Stage.RETURNING ? destStation : originStation;
    }

    BlockPos alightingStation() {
        return stage == Stage.RETURNING ? originStation : destStation;
    }

    /** The current leg from start to end, through any waypoints. */
    List<BlockPos> path() {
        List<BlockPos> path = new ArrayList<>();
        boolean homeward = stage == Stage.RETURNING || stage == Stage.FINISH_HOME;
        path.add(homeward ? destStop : originStop);
        for (int i = 0; i < route.size(); i++) {
            path.add(route.get(homeward ? route.size() - 1 - i : i));
        }
        path.add(homeward ? originMarket : destStop);
        return path;
    }

    /** Higher than any world can be built, so a pin can't be mistaken for a waypoint block. */
    private static final int PIN_Y = 2040;

    /** A stop chosen on the map, with no block to mark it. Its real height isn't known. */
    public static BlockPos pin(int x, int z) {
        return new BlockPos(x, PIN_Y, z);
    }

    public static boolean isPin(BlockPos stop) {
        return stop.getY() == PIN_Y;
    }

    /** Horizontal distance between two points of a route. */
    public static double flatDistance(BlockPos a, BlockPos b) {
        double dx = b.getX() - a.getX();
        double dz = b.getZ() - a.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    public static double pathLength(List<BlockPos> path) {
        double length = 0.0;
        for (int i = 1; i < path.size(); i++) {
            length += flatDistance(path.get(i - 1), path.get(i));
        }
        return length;
    }

    double legLength() {
        return pathLength(path());
    }

    /** Index of the first path point lying further along than {@code distance}. */
    int pointAfter(double distance) {
        List<BlockPos> path = path();
        double along = 0.0;
        for (int i = 1; i < path.size(); i++) {
            along += flatDistance(path.get(i - 1), path.get(i));
            if (along > distance) return i;
        }
        return path.size() - 1;
    }

    /**
     * Moves the party forward to a member's position. Only the stretch just ahead is considered, so a route
     * that doubles back on itself can't make the party skip ahead.
     */
    void noteTravelled(double x, double z) {
        List<BlockPos> path = path();
        double start = 0.0;
        double best = travelled;
        double bestOff = Double.MAX_VALUE;
        for (int i = 1; i < path.size(); i++) {
            BlockPos from = path.get(i - 1);
            BlockPos to = path.get(i);
            double length = flatDistance(from, to);
            if (length >= 1.0 && start + length >= travelled - 8.0 && start <= travelled + 96.0) {
                double along = ((x - from.getX()) * (to.getX() - from.getX())
                        + (z - from.getZ()) * (to.getZ() - from.getZ())) / length;
                along = Math.max(0.0, Math.min(length, along));
                double px = from.getX() + (to.getX() - from.getX()) * along / length;
                double pz = from.getZ() + (to.getZ() - from.getZ()) * along / length;
                double off = Math.hypot(x - px, z - pz);
                if (off < bestOff && start + along <= travelled + 96.0) {
                    bestOff = off;
                    best = start + along;
                }
            }
            start += length;
        }
        travelled = Math.max(travelled, best);
    }

    // ------------------------------------------------------------------ leads

    /** Pack animals are on leads from departure until they are back or settled. */
    boolean usesLeads() {
        return stage == Stage.OUTBOUND || stage == Stage.TRADING || stage == Stage.RETURNING;
    }

    /** The villager leading this animal, dealt out in turn; null for villagers or if none are left. */
    @Nullable
    Member holderOf(Member animal) {
        if (animal.villager) return null;
        List<Member> villagers = new ArrayList<>();
        int index = 0;
        boolean before = true;
        for (Member member : members) {
            if (member.villager) {
                villagers.add(member);
            } else if (member == animal) {
                before = false;
            } else if (before) {
                index++;
            }
        }
        return villagers.isEmpty() ? null : villagers.get(index % villagers.size());
    }

    @Nullable
    Member member(UUID entityId) {
        for (Member member : members) {
            if (member.id.equals(entityId)) return member;
        }
        return null;
    }

    // ------------------------------------------------------------------ saving

    CompoundTag save(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("Id", id);
        tag.putString("Type", type.name());
        tag.putUUID("Owner", owner);
        tag.putUUID("OriginVillage", originVillage);
        tag.putUUID("DestVillage", destVillage);
        tag.put("OriginMarket", NbtUtils.writeBlockPos(originMarket));
        tag.put("DestMarket", NbtUtils.writeBlockPos(destMarket));
        tag.putInt("TravelDays", travelDays);
        tag.putInt("Progress", progress);
        tag.putInt("LastDay", lastDay);
        tag.putString("Stage", stage.name());
        tag.putLong("Purse", purse);
        tag.putDouble("Travelled", travelled);
        tag.putLong("LegRemaining", legRemaining);
        tag.putLong("OriginStop", originStop.asLong());
        tag.putLong("DestStop", destStop.asLong());
        tag.putLongArray("Route", route.stream().mapToLong(BlockPos::asLong).toArray());
        tag.putLongArray("FoundPoints", foundPoints.stream().mapToLong(BlockPos::asLong).toArray());
        tag.putLongArray("RoadPoints", roadPoints.stream().mapToLong(BlockPos::asLong).toArray());
        tag.putBoolean("ByTrain", byTrain);
        if (byTrain) {
            if (trainId != null) tag.putUUID("Train", trainId);
            tag.putLong("OriginStation", originStation.asLong());
            tag.putLong("DestStation", destStation.asLong());
            tag.putInt("Delayed", delayed);
        }

        ListTag memberList = new ListTag();
        for (Member member : members) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("Id", member.id);
            entry.putBoolean("Villager", member.villager);
            entry.putString("Name", member.name);
            entry.put("Snapshot", member.snapshot);
            entry.putBoolean("Stored", member.stored);
            entry.putInt("Generation", member.generation);
            if (member.train != null) entry.putUUID("Train", member.train);
            entry.putBoolean("Crossed", member.crossed);
            memberList.add(entry);
        }
        tag.put("Members", memberList);
        tag.put("Cargo", saveGoods(cargo, registries));
        tag.put("Wants", saveGoods(wants, registries));
        tag.put("Bought", saveGoods(bought, registries));
        return tag;
    }

    static Trip load(CompoundTag tag, HolderLookup.Provider registries) {
        Trip trip = new Trip(
                tag.getUUID("Id"),
                Type.valueOf(tag.getString("Type")),
                tag.getUUID("Owner"),
                tag.getUUID("OriginVillage"),
                tag.getUUID("DestVillage"),
                NbtUtils.readBlockPos(tag, "OriginMarket").orElse(BlockPos.ZERO),
                NbtUtils.readBlockPos(tag, "DestMarket").orElse(BlockPos.ZERO),
                tag.getInt("TravelDays"),
                tag.getInt("LastDay"));
        trip.progress = tag.getInt("Progress");
        trip.stage = Stage.valueOf(tag.getString("Stage"));
        trip.purse = tag.getLong("Purse");
        trip.travelled = tag.getDouble("Travelled");
        trip.legRemaining = tag.contains("LegRemaining") ? tag.getLong("LegRemaining") : -1L;
        if (tag.contains("OriginStop")) trip.originStop = BlockPos.of(tag.getLong("OriginStop"));
        if (tag.contains("DestStop")) trip.destStop = BlockPos.of(tag.getLong("DestStop"));
        for (long packed : tag.getLongArray("Route")) {
            trip.route.add(BlockPos.of(packed));
        }
        for (long packed : tag.getLongArray("FoundPoints")) {
            trip.foundPoints.add(BlockPos.of(packed));
        }
        for (long packed : tag.getLongArray("RoadPoints")) {
            trip.roadPoints.add(BlockPos.of(packed));
        }
        trip.byTrain = tag.getBoolean("ByTrain");
        if (trip.byTrain) {
            trip.trainId = tag.hasUUID("Train") ? tag.getUUID("Train") : null;
            trip.originStation = BlockPos.of(tag.getLong("OriginStation"));
            trip.destStation = BlockPos.of(tag.getLong("DestStation"));
            trip.delayed = tag.getInt("Delayed");
        }

        ListTag memberList = tag.getList("Members", Tag.TAG_COMPOUND);
        for (int i = 0; i < memberList.size(); i++) {
            CompoundTag entry = memberList.getCompound(i);
            Member member = new Member(entry.getUUID("Id"), entry.getBoolean("Villager"), entry.getString("Name"));
            member.snapshot = entry.getCompound("Snapshot");
            member.stored = entry.getBoolean("Stored");
            member.generation = entry.getInt("Generation");
            member.train = entry.hasUUID("Train") ? entry.getUUID("Train") : null;
            member.crossed = entry.getBoolean("Crossed");
            trip.members.add(member);
        }
        loadGoods(tag.getList("Cargo", Tag.TAG_COMPOUND), trip.cargo, registries);
        loadGoods(tag.getList("Wants", Tag.TAG_COMPOUND), trip.wants, registries);
        loadGoods(tag.getList("Bought", Tag.TAG_COMPOUND), trip.bought, registries);
        return trip;
    }

    private static ListTag saveGoods(List<Goods> list, HolderLookup.Provider registries) {
        ListTag out = new ListTag();
        for (Goods goods : list) {
            if (goods.count <= 0) continue;
            CompoundTag entry = new CompoundTag();
            entry.put("Item", goods.stack.save(registries));
            entry.putInt("Count", goods.count);
            out.add(entry);
        }
        return out;
    }

    private static void loadGoods(ListTag in, List<Goods> out, HolderLookup.Provider registries) {
        for (int i = 0; i < in.size(); i++) {
            CompoundTag entry = in.getCompound(i);
            ItemStack.parse(registries, entry.getCompound("Item"))
                    .ifPresent(stack -> out.add(new Goods(stack, entry.getInt("Count"))));
        }
    }
}
