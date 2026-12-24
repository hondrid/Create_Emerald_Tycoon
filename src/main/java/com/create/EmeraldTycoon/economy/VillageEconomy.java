package com.create.EmeraldTycoon.economy;

import com.create.EmeraldTycoon.economy.db.EconomyDatabase;
import com.create.EmeraldTycoon.economy.db.EconomyDatabaseManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

public class VillageEconomy {

    public enum MoodState {
        NORMAL(1.00f, 1.00f, false),
        FESTIVAL(0.75f, 1.15f, false),
        PROTESTING_RIOT(1.35f, 0.85f, true),
        VIOLENT_RIOT(1.60f, 0.65f, true);

        private final float priceMultiplier;
        private final float comfortModifier;
        private final boolean exportsBlocked;

        MoodState(float priceMultiplier, float comfortModifier, boolean exportsBlocked) {
            this.priceMultiplier = priceMultiplier;
            this.comfortModifier = comfortModifier;
            this.exportsBlocked = exportsBlocked;
        }

        public float priceMultiplier() {
            return priceMultiplier;
        }

        public float comfortModifier() {
            return comfortModifier;
        }

        public boolean areExportsBlocked() {
            return exportsBlocked;
        }

        public static MoodState fromName(String name) {
            if (name == null || name.isBlank()) {
                return NORMAL;
            }
            try {
                return MoodState.valueOf(name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return NORMAL;
            }
        }
    }

    private boolean stateDirty;
    private final UUID villageId;
    private long emeraldFragments;
    private final Map<ResourceLocation, Integer> itemStock = new HashMap<>();
    private final Set<ResourceLocation> dirtyItems = new HashSet<>();
    // Items carrying data (enchanted, damaged, named...). itemStock above only counts plain ones,
    // so villagers never eat or craft with these.
    private final Map<ItemKey, Integer> variantStock = new LinkedHashMap<>();
    private final Map<ItemKey, String> variantRows = new HashMap<>(); // the database text for each variant
    private final Set<ItemKey> dirtyVariants = new HashSet<>();
    private final Set<String> staleRows = new HashSet<>();
    private final Map<UUID, ResourceLocation> jobAssignments = new HashMap<>();
    private float comfortMultiplier = 1.0f;
    private MoodState moodState = MoodState.NORMAL;
    private int lastUpdatedDay;
    private int villagerCount;
    private int bedCount;
    // Worked out from the villagers at each census, so they are not stored with the village
    private float healthPenalty;
    private float foodBonus;
    
    private Map<ResourceLocation, Integer> needTargets = Map.of();
    private long needsTick = -1L;
    private long censusTick = -1L;
    // Last count of grown villagers by profession, so trading blocks don't rescan every second
    private Map<VillagerProfession, Integer> census = Map.of();
    private long censusScanTick = -1L;

    public VillageEconomy(UUID villageId, int currentDay) {
        this.villageId = villageId;
        this.emeraldFragments = 0L;
        this.lastUpdatedDay = currentDay;
        this.villagerCount = 0;
        this.bedCount = 0;
        this.stateDirty = true;
    }

    public VillageEconomy(
            UUID villageId,
            long emeraldFragments,
            float comfortMultiplier,
            MoodState moodState,
            int lastUpdatedDay,
            int villagerCount,
            int bedCount
    ) {
        this.villageId = villageId;
        this.emeraldFragments = Math.max(0L, emeraldFragments);
        this.comfortMultiplier = Math.max(0.1f, comfortMultiplier);
        this.moodState = moodState != null ? moodState : MoodState.NORMAL;
        this.lastUpdatedDay = lastUpdatedDay;
        this.villagerCount = Math.max(0, villagerCount);
        this.bedCount = Math.max(0, bedCount);
    }

    /**
     * Returns {@code null} only when no village with this id has been saved. A read that fails throws, so a
     * saved village is never mistaken for a new one and overwritten with an empty bank and stock.
     */
    @Nullable
    public static VillageEconomy loadFromDatabase(UUID villageId, int fallbackDay) throws SQLException {
        EconomyDatabase db = EconomyDatabaseManager.get();
        if (db == null) {
            throw new SQLException("The economy database is not open");
        }
        EconomyDatabase.VillageStateRow state = db.getVillageState(villageId);
        if (state == null) {
            return null;
        }
        VillageEconomy economy = new VillageEconomy(
                villageId,
                state.emeraldFragments(),
                state.comfortMultiplier(),
                MoodState.fromName(state.moodState()),
                state.lastUpdatedDay() > 0 ? state.lastUpdatedDay() : fallbackDay,
                state.villagerCount(),
                state.bedCount()
        );
        economy.itemStock.putAll(db.loadItems(villageId));
        db.loadVariants(villageId, economy);
        economy.jobAssignments.putAll(db.loadJobAssignments(villageId));
        return economy;
    }

    public void syncToDatabase() {
        EconomyDatabaseManager.syncVillageToDatabase(this);
    }

    public UUID getVillageId() {
        return villageId;
    }

    public long getEmeraldFragments() {
        return emeraldFragments;
    }

    public void addEmeraldFragments(long amount) {
        if (amount <= 0L) return;
    	long sum = this.emeraldFragments + amount;
    	emeraldFragments = sum < 0L ? Long.MAX_VALUE : sum;
        setDirty(); 
    }

    public boolean removeEmeraldFragments(long amount) {
        if (amount <= 0L) return true;
        if (this.emeraldFragments < amount) return false;
        this.emeraldFragments -= amount;
        setDirty();
        return true;
    }

    public int getItemStock(ResourceLocation itemId) {
        return itemStock.getOrDefault(itemId, 0);
    }

    public void addItemStock(ResourceLocation itemId, int delta) {
    	dirtyItems.add(itemId);
        if (delta == 0) return;
        int next = Math.max(0, getItemStock(itemId) + delta);
        if (next == 0) {
            itemStock.remove(itemId);
        } else {
            itemStock.put(itemId, next);
        }
    }

    public boolean removeItemStock(ResourceLocation itemId, int amount) {
    	dirtyItems.add(itemId);
        if (amount <= 0) return true;
        int current = getItemStock(itemId);
        if (current < amount) return false;
        int next = current - amount;
        if (next == 0) {
            itemStock.remove(itemId);
        } else {
            itemStock.put(itemId, next);
        }
        return true;
    }

    public Map<ResourceLocation, Integer> getAllItemStock() {
        return Collections.unmodifiableMap(itemStock);
    }

    // ------------------------------------------------------------------ stacks (item + data)

    /** Puts goods into stock, keeping all of their data. */
    public void addStack(ItemStack stack, int count) {
        if (stack.isEmpty() || count <= 0) return;
        if (ItemData.isPlain(stack)) {
            addItemStock(BuiltInRegistries.ITEM.getKey(stack.getItem()), count);
            return;
        }
        ItemKey key = ItemKey.of(stack);
        variantStock.merge(key, count, Integer::sum);
        dirtyVariants.add(key);
    }

    /** Takes exactly this version of the item out of stock. */
    public boolean removeStack(ItemStack stack, int count) {
        if (count <= 0) return true;
        if (ItemData.isPlain(stack)) {
            return removeItemStock(BuiltInRegistries.ITEM.getKey(stack.getItem()), count);
        }
        ItemKey key = ItemKey.of(stack);
        int current = variantStock.getOrDefault(key, 0);
        if (current < count) return false;
        if (current == count) {
            variantStock.remove(key);
        } else {
            variantStock.put(key, current - count);
        }
        dirtyVariants.add(key);
        return true;
    }

    /** Units of exactly this version of the item. */
    public int getStackCount(ItemStack stack) {
        if (ItemData.isPlain(stack)) {
            return getItemStock(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        }
        return variantStock.getOrDefault(ItemKey.of(stack), 0);
    }

    /** Plain and data-bearing units together; this is what saturates the sale price. */
    public int getTotalStock(ResourceLocation itemId) {
        Item item = BuiltInRegistries.ITEM.get(itemId);
        long total = getItemStock(itemId);
        for (Map.Entry<ItemKey, Integer> entry : variantStock.entrySet()) {
            if (entry.getKey().toStack(1).is(item)) {
                total += entry.getValue();
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    /** One sample stack per version of this item in stock, plain first. */
    public List<ItemStack> stockedStacks(Item item) {
        List<ItemStack> out = new ArrayList<>();
        if (getItemStock(BuiltInRegistries.ITEM.getKey(item)) > 0) {
            out.add(new ItemStack(item));
        }
        for (ItemKey key : variantStock.keySet()) {
            ItemStack stack = key.toStack(1);
            if (stack.is(item)) out.add(stack);
        }
        return out;
    }

    public Map<ItemKey, Integer> getVariantStock() {
        return Collections.unmodifiableMap(variantStock);
    }

    // ------------------------------------------------------------------ database support

    /** Used while loading; {@code row} is the stored text of this variant. */
    public void restoreVariant(ItemStack stack, int count, String row) {
        if (ItemData.isPlain(stack)) { // no longer differs from a new item
            addItemStock(BuiltInRegistries.ITEM.getKey(stack.getItem()), count);
            staleRows.add(row);
            return;
        }
        ItemKey key = ItemKey.of(stack);
        variantStock.merge(key, count, Integer::sum);
        if (variantRows.putIfAbsent(key, row) != null) { // two rows for one variant: merge them
            staleRows.add(row);
            dirtyVariants.add(key);
        }
    }

    /** Rows that have to be written or deleted, keyed by stored text; a count of 0 means delete. */
    public Map<String, Map.Entry<ResourceLocation, Integer>> snapshotDirtyVariants(Function<ItemStack, String> encoder) {
        Map<String, Map.Entry<ResourceLocation, Integer>> out = new HashMap<>();
        for (ItemKey key : dirtyVariants) {
            ItemStack stack = key.toStack(1);
            String row = variantRows.computeIfAbsent(key, k -> encoder.apply(stack));
            if (row != null) {
                out.put(row, Map.entry(BuiltInRegistries.ITEM.getKey(stack.getItem()),
                        variantStock.getOrDefault(key, 0)));
            }
        }
        return out;
    }

    public Set<String> getStaleRows() {
        return Collections.unmodifiableSet(staleRows);
    }

    /** What this villager was told to produce each day, or null for the random pick. */
    @Nullable
    public ResourceLocation getJobAssignment(UUID villagerId) {
        return jobAssignments.get(villagerId);
    }

    /** Stores the choice right away; null goes back to a random pick. */
    public void setJobAssignment(UUID villagerId, @Nullable ResourceLocation itemId) {
        if (itemId == null) {
            jobAssignments.remove(villagerId);
        } else {
            jobAssignments.put(villagerId, itemId);
        }
        EconomyDatabaseManager.saveJobAssignment(villageId, villagerId, itemId);
    }

    public float getComfortMultiplier() {
        return comfortMultiplier;
    }

    public void setComfortMultiplier(float comfortMultiplier) {
        this.comfortMultiplier = Math.max(0.1f, comfortMultiplier);
        setDirty();
    }

    public float getHealthPenalty() {
        return healthPenalty;
    }

    public float getFoodBonus() {
        return foodBonus;
    }

    public void setCareModifiers(float healthPenalty, float foodBonus) {
        this.healthPenalty = healthPenalty;
        this.foodBonus = foodBonus;
    }

    public MoodState getMoodState() {
        return moodState;
    }

    public void setMoodState(MoodState moodState) {
        this.moodState = moodState != null ? moodState : MoodState.NORMAL;
        setDirty();
    }

    public boolean areExportsBlocked() {
        return moodState.areExportsBlocked();
    }

    public int getLastUpdatedDay() {
        return lastUpdatedDay;
    }

    public void setLastUpdatedDay(int lastUpdatedDay) {
        this.lastUpdatedDay = lastUpdatedDay;
        setDirty();
    }

    public int getVillagerCount() {
        return villagerCount;
    }

    public void setVillagerCount(int villagerCount) {
        this.villagerCount = Math.max(0, villagerCount);
        setDirty();
    }

    public int getBedCount() {
        return bedCount;
    }

    public void setBedCount(int bedCount) {
        this.bedCount = Math.max(0, bedCount);
        setDirty();
    }

    public Map<VillagerProfession, Integer> getTrackedItems() {
        return Collections.emptyMap();
    }
    
    public boolean isDirty() { 
    	return stateDirty || !dirtyItems.isEmpty() || !dirtyVariants.isEmpty() || !staleRows.isEmpty();
    }
    public boolean isStateDirty() { 
    	return stateDirty; 
    }
    
    public void setDirty()
    {
    	if(!stateDirty)
    	{
    		stateDirty = true;
    	}
    }
    
    public int getNeedTarget(ResourceLocation itemId) {
        if (itemId == null) {
            return 0;
        }
        return needTargets.getOrDefault(itemId, 0);
    }

    public Map<ResourceLocation, Integer> getNeedTargets() {
        return needTargets;
    }

    public long getCensusTick() {
        return censusTick;
    }

    public void setCensusTick(long censusTick) {
        this.censusTick = censusTick;
    }

    public Map<VillagerProfession, Integer> getCensus() {
        return census;
    }

    public long getCensusScanTick() {
        return censusScanTick;
    }

    public void setCensus(Map<VillagerProfession, Integer> census, long tick) {
        this.census = Map.copyOf(census);
        this.censusScanTick = tick;
    }

    public long getNeedsTick() {
        return needsTick;
    }

    public void setNeeds(Map<ResourceLocation, Integer> targets, long tick) {
        this.needTargets = targets != null ? Map.copyOf(targets) : Map.of();
        this.needsTick = tick;
    }
    
    public Map<ResourceLocation, Integer> snapshotDirtyItems() {
        Map<ResourceLocation, Integer> out = new HashMap<>(dirtyItems.size());
        for (ResourceLocation id : dirtyItems) {
            out.put(id, itemStock.getOrDefault(id, 0));
        }
        return out;
    }

    public void clearDirty() {
        stateDirty = false;
        dirtyItems.clear();
        for (ItemKey key : dirtyVariants) {
            if (!variantStock.containsKey(key)) variantRows.remove(key);
        }
        dirtyVariants.clear();
        staleRows.clear();
    }
}