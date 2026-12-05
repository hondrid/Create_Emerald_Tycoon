package com.create.EmeraldTycoon.economy.db;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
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

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.nio.file.Path;
import java.sql.SQLException;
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
            EconomyDatabase db = new EconomyDatabase(economyDir);
            db.seedAllRegisteredItems();
            int overrides = db.applyJsonOverrides();
            instance = db;
            LOGGER.info(
                    "Initialized EmeraldTycoon economy DB at {} ({} JSON overrides applied).",
                    economyDir,
                    overrides
            );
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

    public static synchronized void syncVillageToDatabase(VillageEconomy economy) {
        EconomyDatabase db = instance;
        if (db == null || economy == null) {
            return;
        }

        try {
            db.upsertVillageState(
                    economy.getVillageId(),
                    economy.getEmeraldFragments(),
                    economy.getComfortMultiplier(),
                    economy.getMoodState().name(),
                    economy.areExportsBlocked(),
                    economy.getVillagerCount(),
                    economy.getBedCount(),
                    economy.getLastUpdatedDay()
            );

            for (Map.Entry<ResourceLocation, Integer> entry : economy.getAllItemStock().entrySet()) {
                ResourceLocation itemId = entry.getKey();
                if (itemId == null) {
                    continue;
                }
                int stock = entry.getValue() != null ? entry.getValue() : 0;
                Item item = BuiltInRegistries.ITEM.get(itemId);
                if (item == null || item == Items.AIR) {
                    continue;
                }
                if(stock==0)
                {
                	continue;
                }

                EconomyDatabase.BaselinePrice base = db.getBaselinePrice(itemId);
                long baseBuy = base != null ? base.baseBuyFragments() : 6L;
                long baseSell = base != null ? base.baseSellFragments() : 4L;

                float scarcity = stock <= 4 ? 1.35f : (stock >= 32 ? 0.80f : 1.0f);
                float moodMult = economy.getMoodState().priceMultiplier();
                float comfortAdj = Math.max(0.75f, Math.min(1.25f, 2.0f - economy.getComfortMultiplier()));

                long unitBuy = Math.max(1L, Math.round(baseBuy * scarcity * moodMult * comfortAdj));
                long unitSell = Math.max(1L, Math.round(baseSell * scarcity * moodMult));
                int demandQty = Math.max(0, 16 - stock);

                db.upsertVillageItem(
                        economy.getVillageId(),
                        itemId,
                        stock,
                        demandQty,
                        unitBuy,
                        unitSell
                );
            }
        } catch (SQLException e) {
            LOGGER.error("Failed syncing village {} to EconomyDatabase", economy.getVillageId(), e);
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
    
    public static EconomyDatabase get() {
		return instance;
	}

	public static void setInstance(EconomyDatabase instance) {
		EconomyDatabaseManager.instance = instance;
	}
    
    @SubscribeEvent
    public static synchronized void onServerStopping(ServerStoppingEvent event)
    {
        ServerLevel overworld = event.getServer().overworld();
        VillageEconomySaveData.get(overworld).markEconomyDirty();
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
}