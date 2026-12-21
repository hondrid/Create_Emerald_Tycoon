package com.create.EmeraldTycoon.economy.db;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import com.create.EmeraldTycoon.EmeraldTycoonMain;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.create.EmeraldTycoon.economy.VillageEconomySaveData;
import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@EventBusSubscriber(modid = EmeraldTycoonMain.MODID)
public final class EconomyDatabaseManager {

    private static final Logger LOGGER = LogUtils.getLogger();

    @Nullable
    private static EconomyDatabase instance;

	private EconomyDatabaseManager() {}

    @SubscribeEvent
    public static void onServerAboutToStart(ServerAboutToStartEvent event) {
        initialize(event.getServer());
    }

    public static synchronized void initialize(MinecraftServer server) {
        if (instance != null) {
            return;
        }
        try {
        	Path worldDir = server.getWorldPath(LevelResource.ROOT);
            Path economyDir = worldDir
                    .resolve("emeraldtycoon")
                    .resolve("economy");
            EconomyDatabase db = new EconomyDatabase(economyDir, server.registryAccess());
            instance = db;
        } catch (Exception e) {
            LOGGER.error("Failed to initialize EmeraldTycoon EconomyDatabase", e);
        }
    }


    @Nullable
    public static synchronized EconomyDatabase.VillageStateRow getVillageState(UUID villageId) {
        EconomyDatabase db = instance;
        if (db == null || villageId == null) {
            return null;
        }
        try {
            return db.getVillageState(villageId);
        } catch (SQLException e) {
            LOGGER.error("Failed reading village_state for {}", villageId, e);
            return null;
        }
    }

    public static synchronized boolean deleteVillage(UUID villageId) {
        EconomyDatabase db = instance;
        if (db == null || villageId == null) {
            return false;
        }
        try {
            return db.deleteVillage(villageId);
        } catch (SQLException e) {
            LOGGER.error("Failed deleting village {} from EconomyDatabase", villageId, e);
            return false;
        }
    }

    public static synchronized int flush(Collection<VillageEconomy> economies) {
        EconomyDatabase db = get();
        if (db == null) return 0;
        try {
            return db.flush(economies);
        } catch (SQLException e) {
            LOGGER.error("Failed flushing village economies", e);
            return 0;
        }
    }

    /** Kept so existing calls compile; it now only writes when the economy is dirty. */
    public static void syncVillageToDatabase(VillageEconomy economy) {
        if (economy != null && economy.isDirty()) {
            flush(List.of(economy));
        }
    }

    public static synchronized boolean syncVillageVillagers(
            UUID villageId,
            int currentDay,
            List<EconomyDatabase.VillageVillagerSnapshot> snapshots,
            boolean pruneMissingFromVillage
    ) {
        EconomyDatabase db = instance;
        if (db == null || villageId == null) {
            return false;
        }
        try {
            db.syncVillageVillagersAndTrades(villageId, currentDay, snapshots, pruneMissingFromVillage);
            return true;
        } catch (SQLException e) {
            LOGGER.error("Failed syncing villagers and trades for village {}", villageId, e);
            return false;
        }
    }

    public static synchronized List<EconomyDatabase.VillageVillagerSnapshot> getVillageVillagers(UUID villageId) {
        EconomyDatabase db = instance;
        if (db == null || villageId == null) {
            return List.of();
        }
        try {
            return db.getVillageVillagers(villageId);
        } catch (SQLException e) {
            LOGGER.error("Failed reading villagers for village {}", villageId, e);
            return List.of();
        }
    }

    /** Writes buffered villager diary lines (see VillagerLog). */
    public static synchronized void appendLog(List<com.create.EmeraldTycoon.economy.VillagerLog.Entry> entries) {
        EconomyDatabase db = instance;
        if (db == null || entries.isEmpty()) {
            return;
        }
        try {
            db.appendLog(entries);
        } catch (SQLException e) {
            LOGGER.error("Failed writing villager diary", e);
        }
    }

    /** Newest first. */
    public static synchronized List<com.create.EmeraldTycoon.economy.VillagerProfiler.LogLine> getVillagerLog(UUID villagerId, int limit) {
        EconomyDatabase db = instance;
        if (db == null || villagerId == null) {
            return List.of();
        }
        try {
            return db.loadLog(villagerId, limit);
        } catch (SQLException e) {
            LOGGER.error("Failed reading diary for villager {}", villagerId, e);
            return List.of();
        }
    }

    public static synchronized void saveJobAssignment(UUID villageId, UUID villagerId, @Nullable ResourceLocation itemId) {
        EconomyDatabase db = instance;
        if (db == null || villageId == null || villagerId == null) {
            return;
        }
        try {
            db.setJobAssignment(villageId, villagerId, itemId);
        } catch (SQLException e) {
            LOGGER.error("Failed saving job assignment for villager {}", villagerId, e);
        }
    }
    
    // ------------------------------------------------------------------ crafting requests

    /** Returns false when the request could not be stored (nothing should be charged then). */
    public static synchronized boolean insertRequest(com.create.EmeraldTycoon.economy.CraftingRequest request) {
        EconomyDatabase db = instance;
        if (db == null) {
            return false;
        }
        try {
            db.insertRequest(request);
            return true;
        } catch (SQLException e) {
            LOGGER.error("Failed saving crafting request {}", request.id(), e);
            return false;
        }
    }

    /** Oldest first. */
    public static synchronized List<com.create.EmeraldTycoon.economy.CraftingRequest> getRequests(UUID villageId) {
        EconomyDatabase db = instance;
        if (db == null || villageId == null) {
            return List.of();
        }
        try {
            return db.loadRequests(villageId);
        } catch (SQLException e) {
            LOGGER.error("Failed reading crafting requests for village {}", villageId, e);
            return List.of();
        }
    }

    @Nullable
    public static synchronized com.create.EmeraldTycoon.economy.CraftingRequest findRequest(UUID requestId) {
        EconomyDatabase db = instance;
        if (db == null || requestId == null) {
            return null;
        }
        try {
            return db.findRequest(requestId);
        } catch (SQLException e) {
            LOGGER.error("Failed reading crafting request {}", requestId, e);
            return null;
        }
    }

    public static synchronized int countRequestsForVillager(UUID villagerId) {
        EconomyDatabase db = instance;
        if (db == null || villagerId == null) {
            return 0;
        }
        try {
            return db.countRequestsForVillager(villagerId);
        } catch (SQLException e) {
            LOGGER.error("Failed counting crafting requests for villager {}", villagerId, e);
            return 0;
        }
    }

    public static synchronized void setRequestDone(UUID requestId, int done) {
        EconomyDatabase db = instance;
        if (db == null) {
            return;
        }
        try {
            db.setRequestDone(requestId, done);
        } catch (SQLException e) {
            LOGGER.error("Failed updating crafting request {}", requestId, e);
        }
    }

    public static synchronized void deleteRequest(UUID requestId) {
        EconomyDatabase db = instance;
        if (db == null) {
            return;
        }
        try {
            db.deleteRequest(requestId);
        } catch (SQLException e) {
            LOGGER.error("Failed deleting crafting request {}", requestId, e);
        }
    }

    public static EconomyDatabase get() {
		return instance;
	}

	public static void setInstance(EconomyDatabase instance) {
		EconomyDatabaseManager.instance = instance;
	}
    
    @SubscribeEvent
    public static synchronized void onServerStopping(ServerStoppingEvent event)
    {
        ServerLevel overworld = event.getServer().getLevel(Level.OVERWORLD);
        if (overworld != null) {
            VillageEconomySaveData data = VillageEconomySaveData.get(overworld);
            data.flushDirtyEconomies();
            com.create.EmeraldTycoon.economy.VillagerLog.flush();
            data.setDirty();
        }
    }
    
    @SubscribeEvent
    public static synchronized void onServerStopped(ServerStoppedEvent event) {
        if (instance != null) {
            try {
                instance.close();
            } catch (SQLException e) {
                LOGGER.warn("Error closing EconomyDatabase on server stop", e);
            } finally {
                instance = null;
            }
        }
    }
    
    private static final int FLUSH_INTERVAL_TICKS = 600; // 30 s

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % FLUSH_INTERVAL_TICKS != 0) return;
        com.create.EmeraldTycoon.economy.VillagerLog.flush();
        ServerLevel overworld = server.getLevel(Level.OVERWORLD);
        if (overworld != null) {
            VillageEconomySaveData.get(overworld).flushDirtyEconomies();
        }
    }

}