package com.create.EmeraldTycoon.economy.db;

import com.create.EmeraldTycoon.economy.ItemData;
import com.create.EmeraldTycoon.economy.VillageEconomy;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerData;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class EconomyDatabase implements AutoCloseable {

    private static final Logger LOGGER = LogUtils.getLogger();

    public record VillageStateRow(
            UUID villageId,
            long emeraldFragments,
            float comfortMultiplier,
            String moodState,
            boolean exportsBlocked,
            int villagerCount,
            int bedCount,
            int lastUpdatedDay
    ) {}

    public record VillagerTradeRecord(
            int offerIndex,
            ResourceLocation buyAItemId,
            int buyACount,
            @Nullable ResourceLocation buyBItemId,
            int buyBCount,
            ResourceLocation sellItemId,
            int sellCount,
            int maxUses,
            int usesRemaining,
            float priceMultiplier,
            int xpReward
    ) {}

    public record VillageVillagerSnapshot(
            UUID villagerUuid,
            UUID villageId,
            ResourceLocation professionId,
            int level,
            int lastSeenDay,
            List<VillagerTradeRecord> trades
    ) {
        public static VillageVillagerSnapshot capture(Villager villager, UUID villageId, int currentDay) {
            VillagerData data = villager.getVillagerData();
            ResourceLocation profId = BuiltInRegistries.VILLAGER_PROFESSION.getKey(data.getProfession());
            MerchantOffers offers = villager.getOffers();
            List<VillagerTradeRecord> captured = new ArrayList<>(offers.size());

            for (int i = 0; i < offers.size(); i++) {
                MerchantOffer offer = offers.get(i);
                ItemStack costA = offer.getCostA();
                ItemStack costB = offer.getCostB();
                ItemStack result = offer.getResult();
                if (costA.isEmpty() || result.isEmpty()) {
                    continue;
                }

                ResourceLocation buyAId = BuiltInRegistries.ITEM.getKey(costA.getItem());
                ResourceLocation buyBId = !costB.isEmpty() ? BuiltInRegistries.ITEM.getKey(costB.getItem()) : null;
                int buyBCount = !costB.isEmpty() ? costB.getCount() : 0;
                ResourceLocation sellId = BuiltInRegistries.ITEM.getKey(result.getItem());
                int remaining = Math.max(0, offer.getMaxUses() - offer.getUses());

                captured.add(new VillagerTradeRecord(
                        i,
                        buyAId,
                        costA.getCount(),
                        buyBId,
                        buyBCount,
                        sellId,
                        result.getCount(),
                        offer.getMaxUses(),
                        remaining,
                        offer.getPriceMultiplier(),
                        offer.getXp()
                ));
            }

            return new VillageVillagerSnapshot(
                    villager.getUUID(),
                    villageId,
                    profId,
                    data.getLevel(),
                    currentDay,
                    captured
            );
        }
    }

    private final Path directory;
    private final Path dbPath;
    private final Connection conn;
    private final HolderLookup.Provider registries; // needed to read and write item data

    public EconomyDatabase(Path economyFolder, HolderLookup.Provider registries) throws SQLException, IOException {
        this.registries = registries;
        this.directory = economyFolder;
        Files.createDirectories(this.directory);
        this.dbPath = this.directory.resolve("emeraldtycoon.db").toAbsolutePath().normalize();

        String url = "jdbc:sqlite:" + this.dbPath;
        LOGGER.info("Opening economy database: {}", url);

        Connection opened;
        try {
            // Talk to the driver directly; DriverManager's lookup can miss a driver
            // that lives in a different classloader than the calling code
            opened = new org.sqlite.JDBC().connect(url, new java.util.Properties());
        } catch (Throwable t) {   // Throwable on purpose: catches LinkageError / UnsatisfiedLinkError too
            LOGGER.error("SQLite driver failed ({}: {})", t.getClass().getName(), t.getMessage(), t);
            throw new SQLException("Could not open " + url, t);
        }
        if (opened == null) {
            throw new SQLException("SQLite driver rejected URL " + url);
        }
        this.conn = opened;

        initSchema();
        LOGGER.info("Economy database ready ({} bytes on disk)", Files.exists(dbPath) ? Files.size(dbPath) : -1);
    }
    
    private void initSchema() throws SQLException {
        try (Statement st = conn.createStatement()) {
        	int version = 0;
        	try (ResultSet rs = st.executeQuery("PRAGMA user_version;")) {
        	    if (rs.next()) version = rs.getInt(1);
        	}
        	if (version < 2) {
        	    st.execute("DROP TABLE IF EXISTS village_market_items;");
        	    st.execute("DROP TABLE IF EXISTS baseline_prices;");
        	}
            st.execute("PRAGMA journal_mode = WAL;");
            st.execute("PRAGMA synchronous = NORMAL;");
            st.execute("PRAGMA foreign_keys = ON;");
            st.execute("PRAGMA busy_timeout = 5000;");

            st.execute("""
            	    CREATE TABLE IF NOT EXISTS village_market_items (
            	        village_id TEXT NOT NULL,
            	        item_id    TEXT NOT NULL,
            	        stock      INTEGER NOT NULL CHECK (stock > 0),
            	        PRIMARY KEY (village_id, item_id),
            	        FOREIGN KEY (village_id) REFERENCES village_state(village_id) ON DELETE CASCADE
            	    ) WITHOUT ROWID;
            	""");
            st.execute("PRAGMA user_version = 2;");
            
            st.execute("""
                CREATE TABLE IF NOT EXISTS village_state (
                    village_id         TEXT PRIMARY KEY,
                    emerald_fragments  INTEGER NOT NULL DEFAULT 0 CHECK (emerald_fragments >= 0),
                    comfort_multiplier REAL NOT NULL DEFAULT 1.0 CHECK (comfort_multiplier >= 0.1),
                    mood_state         TEXT NOT NULL DEFAULT 'NORMAL',
                    exports_blocked    INTEGER NOT NULL DEFAULT 0,
                    villager_count     INTEGER NOT NULL DEFAULT 0 CHECK (villager_count >= 0),
                    bed_count          INTEGER NOT NULL DEFAULT 0 CHECK (bed_count >= 0),
                    last_updated_day   INTEGER NOT NULL DEFAULT 0
                );
            """);

            // Items with data (enchantments, damage, names...), one row per exact variant
            st.execute("""
                CREATE TABLE IF NOT EXISTS village_item_variants (
                    village_id TEXT NOT NULL,
                    data       TEXT NOT NULL,
                    item_id    TEXT NOT NULL,
                    stock      INTEGER NOT NULL CHECK (stock > 0),
                    PRIMARY KEY (village_id, data),
                    FOREIGN KEY (village_id) REFERENCES village_state(village_id) ON DELETE CASCADE
                ) WITHOUT ROWID;
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS village_villagers (
                    villager_uuid   TEXT PRIMARY KEY,
                    village_id      TEXT NOT NULL,
                    profession      TEXT NOT NULL,
                    villager_level  INTEGER NOT NULL DEFAULT 1 CHECK (villager_level >= 1),
                    last_seen_day   INTEGER NOT NULL DEFAULT 0,
                    FOREIGN KEY (village_id) REFERENCES village_state(village_id) ON DELETE CASCADE
                );
            """);

            st.execute("""
                CREATE TABLE IF NOT EXISTS villager_trades (
                    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
                    villager_uuid       TEXT NOT NULL,
                    village_id          TEXT NOT NULL,
                    offer_index         INTEGER NOT NULL CHECK (offer_index >= 0),
                    buy_a_item_id       TEXT NOT NULL,
                    buy_a_count         INTEGER NOT NULL DEFAULT 1 CHECK (buy_a_count >= 0),
                    buy_b_item_id       TEXT,
                    buy_b_count         INTEGER NOT NULL DEFAULT 0 CHECK (buy_b_count >= 0),
                    sell_item_id        TEXT NOT NULL,
                    sell_count          INTEGER NOT NULL DEFAULT 1 CHECK (sell_count >= 0),
                    max_uses            INTEGER NOT NULL DEFAULT 16 CHECK (max_uses >= 0),
                    uses_remaining      INTEGER NOT NULL DEFAULT 16 CHECK (uses_remaining >= 0),
                    price_multiplier    REAL NOT NULL DEFAULT 1.0,
                    xp_reward           INTEGER NOT NULL DEFAULT 1,
                    UNIQUE(villager_uuid, offer_index),
                    FOREIGN KEY (villager_uuid) REFERENCES village_villagers(villager_uuid) ON DELETE CASCADE,
                    FOREIGN KEY (village_id) REFERENCES village_state(village_id) ON DELETE CASCADE
                );
            """);

            st.execute("CREATE INDEX IF NOT EXISTS idx_village_villagers_village ON village_villagers(village_id);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_villager_trades_villager ON villager_trades(villager_uuid);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_villager_trades_village ON villager_trades(village_id);");

            st.execute("""
                CREATE TABLE IF NOT EXISTS villager_log (
                    id             INTEGER PRIMARY KEY AUTOINCREMENT,
                    villager_uuid  TEXT NOT NULL,
                    village_id     TEXT NOT NULL,
                    day            INTEGER NOT NULL DEFAULT 0,
                    message        TEXT NOT NULL
                );
            """);
            st.execute("CREATE INDEX IF NOT EXISTS idx_villager_log_villager ON villager_log(villager_uuid, id);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_villager_log_village ON villager_log(village_id);");

            st.execute("""
                CREATE TABLE IF NOT EXISTS villager_jobs (
                    villager_uuid  TEXT PRIMARY KEY,
                    village_id     TEXT NOT NULL,
                    item_id        TEXT NOT NULL
                );
            """);
            st.execute("CREATE INDEX IF NOT EXISTS idx_villager_jobs_village ON villager_jobs(village_id);");

            // Player crafting requests. Oldest first is rowid order.
            st.execute("""
                CREATE TABLE IF NOT EXISTS villager_requests (
                    id             TEXT PRIMARY KEY,
                    village_id     TEXT NOT NULL,
                    villager_uuid  TEXT NOT NULL,
                    owner_uuid     TEXT NOT NULL,
                    owner_name     TEXT NOT NULL,
                    result_item    TEXT NOT NULL,
                    result_count   INTEGER NOT NULL,
                    crafts_total   INTEGER NOT NULL,
                    crafts_done    INTEGER NOT NULL DEFAULT 0,
                    fee_paid       INTEGER NOT NULL DEFAULT 0,
                    created_day    INTEGER NOT NULL DEFAULT 0
                );
            """);
            st.execute("CREATE INDEX IF NOT EXISTS idx_villager_requests_village ON villager_requests(village_id);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_villager_requests_villager ON villager_requests(villager_uuid);");
        }

        migrateVillageStateColumnsIfNeeded();
    }

    private void migrateVillageStateColumnsIfNeeded() throws SQLException {
        Set<String> columns = new HashSet<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("PRAGMA table_info(village_state);")) {
            while (rs.next()) {
                columns.add(rs.getString("name"));
            }
        }

        if (!columns.contains("comfort_multiplier")) {
            try (Statement st = conn.createStatement()) {
                st.execute("ALTER TABLE village_state ADD COLUMN comfort_multiplier REAL NOT NULL DEFAULT 1.0;");
            }
        }
        if (!columns.contains("exports_blocked")) {
            try (Statement st = conn.createStatement()) {
                st.execute("ALTER TABLE village_state ADD COLUMN exports_blocked INTEGER NOT NULL DEFAULT 0;");
            }
        }
    }

    @Nullable
    public VillageStateRow getVillageState(UUID villageId) throws SQLException {
        String sql = """
                SELECT village_id, emerald_fragments, comfort_multiplier, mood_state,
                       exports_blocked, villager_count, bed_count, last_updated_day
                FROM village_state
                WHERE village_id = ?;
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villageId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                UUID parsedId = UUID.fromString(rs.getString("village_id"));
                return new VillageStateRow(
                        parsedId,
                        rs.getLong("emerald_fragments"),
                        rs.getFloat("comfort_multiplier"),
                        rs.getString("mood_state"),
                        rs.getInt("exports_blocked") != 0,
                        rs.getInt("villager_count"),
                        rs.getInt("bed_count"),
                        rs.getInt("last_updated_day")
                );
            }
        }
    }

    public boolean deleteVillage(UUID villageId) throws SQLException {
        String deleteTradesSql = "DELETE FROM villager_trades WHERE village_id = ?;";
        String deleteVillagersSql = "DELETE FROM village_villagers WHERE village_id = ?;";
        String deleteItemsSql = "DELETE FROM village_market_items WHERE village_id = ?;";
        String deleteStateSql = "DELETE FROM village_state WHERE village_id = ?;";

        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            try (PreparedStatement psTrades = conn.prepareStatement(deleteTradesSql)) {
                psTrades.setString(1, villageId.toString());
                psTrades.executeUpdate();
            }
            try (PreparedStatement psVillagers = conn.prepareStatement(deleteVillagersSql)) {
                psVillagers.setString(1, villageId.toString());
                psVillagers.executeUpdate();
            }
            try (PreparedStatement psItems = conn.prepareStatement(deleteItemsSql)) {
                psItems.setString(1, villageId.toString());
                psItems.executeUpdate();
            }
            try (PreparedStatement psVariants = conn.prepareStatement("DELETE FROM village_item_variants WHERE village_id = ?;")) {
                psVariants.setString(1, villageId.toString());
                psVariants.executeUpdate();
            }
            try (PreparedStatement psLog = conn.prepareStatement("DELETE FROM villager_log WHERE village_id = ?;")) {
                psLog.setString(1, villageId.toString());
                psLog.executeUpdate();
            }
            try (PreparedStatement psJobs = conn.prepareStatement("DELETE FROM villager_jobs WHERE village_id = ?;")) {
                psJobs.setString(1, villageId.toString());
                psJobs.executeUpdate();
            }
            try (PreparedStatement psRequests = conn.prepareStatement("DELETE FROM villager_requests WHERE village_id = ?;")) {
                psRequests.setString(1, villageId.toString());
                psRequests.executeUpdate();
            }
            int removed;
            try (PreparedStatement psState = conn.prepareStatement(deleteStateSql)) {
                psState.setString(1, villageId.toString());
                removed = psState.executeUpdate();
            }
            conn.commit();
            return removed > 0;
        } catch (SQLException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(prevAutoCommit);
        }
    }

    public void upsertVillageState(
            UUID villageId,
            long emeraldFragments,
            float comfortMultiplier,
            String moodState,
            boolean exportsBlocked,
            int villagerCount,
            int bedCount,
            int lastUpdatedDay
    ) throws SQLException {
        String sql = """
                INSERT INTO village_state
                    (village_id, emerald_fragments, comfort_multiplier, mood_state,
                     exports_blocked, villager_count, bed_count, last_updated_day)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(village_id) DO UPDATE SET
                    emerald_fragments  = excluded.emerald_fragments,
                    comfort_multiplier = excluded.comfort_multiplier,
                    mood_state         = excluded.mood_state,
                    exports_blocked    = excluded.exports_blocked,
                    villager_count     = excluded.villager_count,
                    bed_count          = excluded.bed_count,
                    last_updated_day   = excluded.last_updated_day;
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villageId.toString());
            ps.setLong(2, Math.max(0L, emeraldFragments));
            ps.setFloat(3, Math.max(0.1f, comfortMultiplier));
            ps.setString(4, moodState != null && !moodState.isBlank() ? moodState : "NORMAL");
            ps.setInt(5, exportsBlocked ? 1 : 0);
            ps.setInt(6, Math.max(0, villagerCount));
            ps.setInt(7, Math.max(0, bedCount));
            ps.setInt(8, lastUpdatedDay);
            ps.executeUpdate();
        }
    }

    public void syncVillageVillagersAndTrades(
            UUID villageId,
            int currentDay,
            List<VillageVillagerSnapshot> snapshots,
            boolean pruneMissingFromVillage
    ) throws SQLException {
        String upsertVillagerSql = """
                INSERT INTO village_villagers
                    (villager_uuid, village_id, profession, villager_level, last_seen_day)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(villager_uuid) DO UPDATE SET
                    village_id     = excluded.village_id,
                    profession     = excluded.profession,
                    villager_level = excluded.villager_level,
                    last_seen_day  = excluded.last_seen_day;
                """;

        String deleteTradesForVillagerSql = "DELETE FROM villager_trades WHERE villager_uuid = ?;";

        String insertTradeSql = """
                INSERT INTO villager_trades (
                    villager_uuid, village_id, offer_index,
                    buy_a_item_id, buy_a_count, buy_b_item_id, buy_b_count,
                    sell_item_id, sell_count, max_uses, uses_remaining,
                    price_multiplier, xp_reward
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """;

        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            Set<String> activeUuids = new HashSet<>();

            try (PreparedStatement vStmt = conn.prepareStatement(upsertVillagerSql);
                 PreparedStatement delTradesStmt = conn.prepareStatement(deleteTradesForVillagerSql);
                 PreparedStatement tStmt = conn.prepareStatement(insertTradeSql)) {

                for (VillageVillagerSnapshot snap : snapshots) {
                    if (snap == null || snap.villagerUuid() == null) {
                        continue;
                    }
                    String vUuid = snap.villagerUuid().toString();
                    activeUuids.add(vUuid);

                    ResourceLocation profId = snap.professionId() != null
                            ? snap.professionId()
                            : ResourceLocation.fromNamespaceAndPath("minecraft", "none");

                    vStmt.setString(1, vUuid);
                    vStmt.setString(2, villageId.toString());
                    vStmt.setString(3, profId.toString());
                    vStmt.setInt(4, Math.max(1, snap.level()));
                    vStmt.setInt(5, currentDay);
                    vStmt.addBatch();

                    delTradesStmt.setString(1, vUuid);
                    delTradesStmt.addBatch();

                    for (VillagerTradeRecord tr : snap.trades()) {
                        if (tr == null || tr.buyAItemId() == null || tr.sellItemId() == null) {
                            continue;
                        }
                        tStmt.setString(1, vUuid);
                        tStmt.setString(2, villageId.toString());
                        tStmt.setInt(3, Math.max(0, tr.offerIndex()));
                        tStmt.setString(4, tr.buyAItemId().toString());
                        tStmt.setInt(5, Math.max(0, tr.buyACount()));
                        if (tr.buyBItemId() != null) {
                            tStmt.setString(6, tr.buyBItemId().toString());
                            tStmt.setInt(7, Math.max(0, tr.buyBCount()));
                        } else {
                            tStmt.setNull(6, Types.VARCHAR);
                            tStmt.setInt(7, 0);
                        }
                        tStmt.setString(8, tr.sellItemId().toString());
                        tStmt.setInt(9, Math.max(0, tr.sellCount()));
                        tStmt.setInt(10, Math.max(0, tr.maxUses()));
                        tStmt.setInt(11, Math.max(0, tr.usesRemaining()));
                        tStmt.setFloat(12, tr.priceMultiplier());
                        tStmt.setInt(13, tr.xpReward());
                        tStmt.addBatch();
                    }
                }

                vStmt.executeBatch();
                delTradesStmt.executeBatch();
                tStmt.executeBatch();
            }

            if (pruneMissingFromVillage) {
                List<String> staleUuids = new ArrayList<>();
                try (PreparedStatement selStmt = conn.prepareStatement(
                        "SELECT villager_uuid FROM village_villagers WHERE village_id = ?;")) {
                    selStmt.setString(1, villageId.toString());
                    try (ResultSet rs = selStmt.executeQuery()) {
                        while (rs.next()) {
                            String id = rs.getString("villager_uuid");
                            if (!activeUuids.contains(id)) {
                                staleUuids.add(id);
                            }
                        }
                    }
                }

                if (!staleUuids.isEmpty()) {
                    try (PreparedStatement delVStmt = conn.prepareStatement(
                            "DELETE FROM village_villagers WHERE villager_uuid = ?;")) {
                        for (String staleUuid : staleUuids) {
                            delVStmt.setString(1, staleUuid);
                            delVStmt.addBatch();
                        }
                        delVStmt.executeBatch();
                    }
                }
            }

            conn.commit();
        } catch (SQLException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(prevAutoCommit);
        }
    }

    public List<VillageVillagerSnapshot> getVillageVillagers(UUID villageId) throws SQLException {
        String villagerSql = """
                SELECT villager_uuid, village_id, profession, villager_level, last_seen_day
                FROM village_villagers
                WHERE village_id = ?
                ORDER BY profession ASC, villager_uuid ASC;
                """;
        String tradeSql = """
                SELECT offer_index, buy_a_item_id, buy_a_count, buy_b_item_id, buy_b_count,
                       sell_item_id, sell_count, max_uses, uses_remaining, price_multiplier, xp_reward
                FROM villager_trades
                WHERE villager_uuid = ?
                ORDER BY offer_index ASC;
                """;

        List<VillageVillagerSnapshot> result = new ArrayList<>();
        try (PreparedStatement vPs = conn.prepareStatement(villagerSql);
             PreparedStatement tPs = conn.prepareStatement(tradeSql)) {
            vPs.setString(1, villageId.toString());
            try (ResultSet vRs = vPs.executeQuery()) {
                while (vRs.next()) {
                    UUID vUuid = UUID.fromString(vRs.getString("villager_uuid"));
                    UUID vVillageId = UUID.fromString(vRs.getString("village_id"));
                    ResourceLocation profId = ResourceLocation.tryParse(vRs.getString("profession"));
                    int level = vRs.getInt("villager_level");
                    int lastSeen = vRs.getInt("last_seen_day");

                    List<VillagerTradeRecord> trades = new ArrayList<>();
                    tPs.setString(1, vUuid.toString());
                    try (ResultSet tRs = tPs.executeQuery()) {
                        while (tRs.next()) {
                            ResourceLocation buyA = ResourceLocation.tryParse(tRs.getString("buy_a_item_id"));
                            String buyBStr = tRs.getString("buy_b_item_id");
                            ResourceLocation buyB = buyBStr != null ? ResourceLocation.tryParse(buyBStr) : null;
                            ResourceLocation sell = ResourceLocation.tryParse(tRs.getString("sell_item_id"));
                            if (buyA == null || sell == null) {
                                continue;
                            }
                            trades.add(new VillagerTradeRecord(
                                    tRs.getInt("offer_index"),
                                    buyA,
                                    tRs.getInt("buy_a_count"),
                                    buyB,
                                    tRs.getInt("buy_b_count"),
                                    sell,
                                    tRs.getInt("sell_count"),
                                    tRs.getInt("max_uses"),
                                    tRs.getInt("uses_remaining"),
                                    tRs.getFloat("price_multiplier"),
                                    tRs.getInt("xp_reward")
                            ));
                        }
                    }

                    result.add(new VillageVillagerSnapshot(vUuid, vVillageId, profId, level, lastSeen, trades));
                }
            }
        }
        return result;
    }

    private static final int LOG_KEEP = 60;

    /** Appends diary lines in one transaction and trims each villager to their newest LOG_KEEP lines. */
    public synchronized void appendLog(List<com.create.EmeraldTycoon.economy.VillagerLog.Entry> entries) throws SQLException {
        if (entries.isEmpty()) {
            return;
        }
        String insertSql = "INSERT INTO villager_log (villager_uuid, village_id, day, message) VALUES (?, ?, ?, ?);";
        String pruneSql = """
                DELETE FROM villager_log
                WHERE villager_uuid = ?
                  AND id NOT IN (SELECT id FROM villager_log WHERE villager_uuid = ? ORDER BY id DESC LIMIT ?);
                """;
        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try (PreparedStatement insert = conn.prepareStatement(insertSql);
             PreparedStatement prune = conn.prepareStatement(pruneSql)) {
            Set<UUID> touched = new HashSet<>();
            for (com.create.EmeraldTycoon.economy.VillagerLog.Entry e : entries) {
                insert.setString(1, e.villagerId().toString());
                insert.setString(2, e.villageId().toString());
                insert.setInt(3, e.day());
                insert.setString(4, e.text());
                insert.addBatch();
                touched.add(e.villagerId());
            }
            insert.executeBatch();
            for (UUID id : touched) {
                prune.setString(1, id.toString());
                prune.setString(2, id.toString());
                prune.setInt(3, LOG_KEEP);
                prune.addBatch();
            }
            prune.executeBatch();
            conn.commit();
        } catch (SQLException ex) {
            conn.rollback();
            throw ex;
        } finally {
            conn.setAutoCommit(prevAutoCommit);
        }
    }

    /** Newest first. */
    public synchronized List<com.create.EmeraldTycoon.economy.VillagerProfiler.LogLine> loadLog(UUID villagerId, int limit) throws SQLException {
        List<com.create.EmeraldTycoon.economy.VillagerProfiler.LogLine> out = new ArrayList<>();
        String sql = "SELECT day, message FROM villager_log WHERE villager_uuid = ? ORDER BY id DESC LIMIT ?;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villagerId.toString());
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new com.create.EmeraldTycoon.economy.VillagerProfiler.LogLine(rs.getInt("day"), rs.getString("message")));
                }
            }
        }
        return out;
    }

    public synchronized Map<UUID, ResourceLocation> loadJobAssignments(UUID villageId) throws SQLException {
        Map<UUID, ResourceLocation> out = new HashMap<>();
        String sql = "SELECT villager_uuid, item_id FROM villager_jobs WHERE village_id = ?;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villageId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ResourceLocation item = ResourceLocation.tryParse(rs.getString("item_id"));
                    if (item != null) {
                        out.put(UUID.fromString(rs.getString("villager_uuid")), item);
                    }
                }
            }
        }
        return out;
    }

    /** Saves one villager's production choice; a null item removes it (random pick again). */
    public synchronized void setJobAssignment(UUID villageId, UUID villagerId, @Nullable ResourceLocation itemId) throws SQLException {
        if (itemId == null) {
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM villager_jobs WHERE villager_uuid = ?;")) {
                ps.setString(1, villagerId.toString());
                ps.executeUpdate();
            }
            return;
        }
        String sql = """
                INSERT INTO villager_jobs (villager_uuid, village_id, item_id) VALUES (?, ?, ?)
                ON CONFLICT(villager_uuid) DO UPDATE SET
                    village_id = excluded.village_id,
                    item_id    = excluded.item_id;
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villagerId.toString());
            ps.setString(2, villageId.toString());
            ps.setString(3, itemId.toString());
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------------ crafting requests

    public synchronized void insertRequest(com.create.EmeraldTycoon.economy.CraftingRequest r) throws SQLException {
        String sql = """
                INSERT INTO villager_requests
                    (id, village_id, villager_uuid, owner_uuid, owner_name, result_item, result_count,
                     crafts_total, crafts_done, fee_paid, created_day)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, r.id().toString());
            ps.setString(2, r.villageId().toString());
            ps.setString(3, r.villagerId().toString());
            ps.setString(4, r.ownerId().toString());
            ps.setString(5, r.ownerName());
            ps.setString(6, r.item().toString());
            ps.setInt(7, r.resultCount());
            ps.setInt(8, r.total());
            ps.setInt(9, r.done());
            ps.setLong(10, r.feePaid());
            ps.setInt(11, r.createdDay());
            ps.executeUpdate();
        }
    }

    /** Oldest first. */
    public synchronized List<com.create.EmeraldTycoon.economy.CraftingRequest> loadRequests(UUID villageId) throws SQLException {
        List<com.create.EmeraldTycoon.economy.CraftingRequest> out = new ArrayList<>();
        String sql = "SELECT * FROM villager_requests WHERE village_id = ? ORDER BY rowid ASC;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villageId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    com.create.EmeraldTycoon.economy.CraftingRequest request = readRequest(rs);
                    if (request != null) {
                        out.add(request);
                    }
                }
            }
        }
        return out;
    }

    @Nullable
    public synchronized com.create.EmeraldTycoon.economy.CraftingRequest findRequest(UUID requestId) throws SQLException {
        String sql = "SELECT * FROM villager_requests WHERE id = ?;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, requestId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readRequest(rs) : null;
            }
        }
    }

    public synchronized int countRequestsForVillager(UUID villagerId) throws SQLException {
        String sql = "SELECT COUNT(*) FROM villager_requests WHERE villager_uuid = ?;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villagerId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public synchronized void setRequestDone(UUID requestId, int done) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("UPDATE villager_requests SET crafts_done = ? WHERE id = ?;")) {
            ps.setInt(1, done);
            ps.setString(2, requestId.toString());
            ps.executeUpdate();
        }
    }

    public synchronized void deleteRequest(UUID requestId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("DELETE FROM villager_requests WHERE id = ?;")) {
            ps.setString(1, requestId.toString());
            ps.executeUpdate();
        }
    }

    @Nullable
    private static com.create.EmeraldTycoon.economy.CraftingRequest readRequest(ResultSet rs) throws SQLException {
        ResourceLocation item = ResourceLocation.tryParse(rs.getString("result_item"));
        if (item == null) {
            return null;
        }
        return new com.create.EmeraldTycoon.economy.CraftingRequest(
                UUID.fromString(rs.getString("id")),
                UUID.fromString(rs.getString("village_id")),
                UUID.fromString(rs.getString("villager_uuid")),
                UUID.fromString(rs.getString("owner_uuid")),
                rs.getString("owner_name"),
                item,
                rs.getInt("result_count"),
                rs.getInt("crafts_total"),
                rs.getInt("crafts_done"),
                rs.getLong("fee_paid"),
                rs.getInt("created_day"));
    }

    public synchronized Map<ResourceLocation, Integer> loadItems(UUID villageId) throws SQLException {
        Map<ResourceLocation, Integer> out = new HashMap<>();
        String sql = "SELECT item_id, stock FROM village_market_items WHERE village_id = ?;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villageId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ResourceLocation id = ResourceLocation.tryParse(rs.getString("item_id"));
                    // Rows for items from a removed mod stay in the file but aren't loaded
                    if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                        out.put(id, rs.getInt("stock"));
                    }
                }
            }
        }
        return out;
    }

    /** Rows that can't be read right now (e.g. a removed mod) stay in the file untouched. */
    public synchronized void loadVariants(UUID villageId, VillageEconomy economy) throws SQLException {
        String sql = "SELECT data, item_id, stock FROM village_item_variants WHERE village_id = ?;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villageId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String data = rs.getString("data");
                    ResourceLocation id = ResourceLocation.tryParse(rs.getString("item_id"));
                    if (id == null || !BuiltInRegistries.ITEM.containsKey(id)) {
                        continue;
                    }
                    ItemStack stack;
                    try {
                        stack = ItemData.decode(data, registries);
                    } catch (RuntimeException e) {
                        stack = ItemStack.EMPTY;
                    }
                    if (stack.isEmpty()) {
                        LOGGER.warn("Unreadable stored item {} in village {}; leaving it in the database", id, villageId);
                        continue;
                    }
                    economy.restoreVariant(stack, rs.getInt("stock"), data);
                }
            }
        }
    }

    private String encodeOrNull(ItemStack stack) {
        try {
            return ItemData.encode(stack, registries);
        } catch (RuntimeException e) {
            LOGGER.error("Could not encode item data for {}", stack, e);
            return null;
        }
    }

    /** Writes every dirty village in ONE transaction. Must run on the server thread. */
    public synchronized int flush(Collection<VillageEconomy> economies) throws SQLException {
        List<VillageEconomy> dirty = new ArrayList<>();
        for (VillageEconomy e : economies) {
            if (e.isDirty()) dirty.add(e);
        }
        if (dirty.isEmpty()) return 0;

        String stateSql = """
                INSERT INTO village_state
                    (village_id, emerald_fragments, comfort_multiplier, mood_state,
                     exports_blocked, villager_count, bed_count, last_updated_day)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(village_id) DO UPDATE SET
                    emerald_fragments  = excluded.emerald_fragments,
                    comfort_multiplier = excluded.comfort_multiplier,
                    mood_state         = excluded.mood_state,
                    exports_blocked    = excluded.exports_blocked,
                    villager_count     = excluded.villager_count,
                    bed_count          = excluded.bed_count,
                    last_updated_day   = excluded.last_updated_day;
                """;
        String upsertItem = """
                INSERT INTO village_market_items (village_id, item_id, stock) VALUES (?, ?, ?)
                ON CONFLICT(village_id, item_id) DO UPDATE SET stock = excluded.stock;
                """;
        String deleteItem = "DELETE FROM village_market_items WHERE village_id = ? AND item_id = ?;";
        String upsertVariant = """
                INSERT INTO village_item_variants (village_id, data, item_id, stock) VALUES (?, ?, ?, ?)
                ON CONFLICT(village_id, data) DO UPDATE SET stock = excluded.stock;
                """;
        String deleteVariant = "DELETE FROM village_item_variants WHERE village_id = ? AND data = ?;";

        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try (PreparedStatement state = conn.prepareStatement(stateSql);
             PreparedStatement up = conn.prepareStatement(upsertItem);
             PreparedStatement del = conn.prepareStatement(deleteItem);
             PreparedStatement upVariant = conn.prepareStatement(upsertVariant);
             PreparedStatement delVariant = conn.prepareStatement(deleteVariant)) {
            for (VillageEconomy e : dirty) {
                String vid = e.getVillageId().toString();
                if (e.isStateDirty()) {
                    state.setString(1, vid);
                    state.setLong(2, Math.max(0L, e.getEmeraldFragments()));
                    state.setFloat(3, Math.max(0.1f, e.getComfortMultiplier()));
                    state.setString(4, e.getMoodState().name());
                    state.setInt(5, e.areExportsBlocked() ? 1 : 0);
                    state.setInt(6, Math.max(0, e.getVillagerCount()));
                    state.setInt(7, Math.max(0, e.getBedCount()));
                    state.setInt(8, e.getLastUpdatedDay());
                    state.addBatch();
                }
                for (Map.Entry<ResourceLocation, Integer> change : e.snapshotDirtyItems().entrySet()) {
                    PreparedStatement target = change.getValue() > 0 ? up : del;
                    target.setString(1, vid);
                    target.setString(2, change.getKey().toString());
                    if (change.getValue() > 0) target.setInt(3, change.getValue());
                    target.addBatch();
                }
                for (String row : e.getStaleRows()) {
                    delVariant.setString(1, vid);
                    delVariant.setString(2, row);
                    delVariant.addBatch();
                }
                for (var change : e.snapshotDirtyVariants(this::encodeOrNull).entrySet()) {
                    int stock = change.getValue().getValue();
                    PreparedStatement target = stock > 0 ? upVariant : delVariant;
                    target.setString(1, vid);
                    target.setString(2, change.getKey());
                    if (stock > 0) {
                        target.setString(3, change.getValue().getKey().toString());
                        target.setInt(4, stock);
                    }
                    target.addBatch();
                }
            }
            state.executeBatch();   // state rows first: item rows reference them
            up.executeBatch();
            del.executeBatch();     // sold-out items are deleted, which fixes the resurrection bug
            delVariant.executeBatch();
            upVariant.executeBatch();
            conn.commit();
        } catch (SQLException ex) {
            conn.rollback();
            throw ex;               // dirty flags stay set, so the next flush retries
        } finally {
            conn.setAutoCommit(prevAutoCommit);
        }
        dirty.forEach(VillageEconomy::clearDirty);
        return dirty.size();
    }
    
    
    @Override
    public void close() throws SQLException {
        if (!conn.isClosed()) {
            conn.close();
        }
    }
}