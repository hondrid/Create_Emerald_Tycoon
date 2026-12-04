package com.create.EmeraldTycoon.economy.db;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class EconomyDatabase implements AutoCloseable {

    private static final Logger LOGGER = LogUtils.getLogger();

    public record BaselinePrice(
            String itemId,
            long baseBuyFragments,
            long baseSellFragments,
            String source
    ) {}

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

    public record MarketItemRow(
            String itemId,
            int stock,
            int demandQty,
            long unitBuyFragments,
            long unitSellFragments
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

    public EconomyDatabase(Path economyFolder) throws SQLException, IOException {
        this.directory = economyFolder;
        Files.createDirectories(this.directory);
        this.dbPath = this.directory.resolve("emeraldtycoon.db");

        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver not found on classpath", e);
        }

        String jdbcUrl = "jdbc:sqlite:" + this.dbPath.toAbsolutePath();
        this.conn = DriverManager.getConnection(jdbcUrl);
        initSchema();
        createSampleOverrideIfMissing();
    }

    private void initSchema() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA journal_mode = WAL;");
            st.execute("PRAGMA synchronous = NORMAL;");
            st.execute("PRAGMA foreign_keys = ON;");
            st.execute("PRAGMA busy_timeout = 5000;");

            st.execute("""
                CREATE TABLE IF NOT EXISTS baseline_prices (
                    item_id             TEXT PRIMARY KEY,
                    base_buy_fragments  INTEGER NOT NULL CHECK (base_buy_fragments >= 1),
                    base_sell_fragments INTEGER NOT NULL CHECK (base_sell_fragments >= 1),
                    source              TEXT NOT NULL DEFAULT 'default',
                    updated_at_epoch_ms INTEGER NOT NULL
                );
            """);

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

            st.execute("""
                CREATE TABLE IF NOT EXISTS village_market_items (
                    village_id          TEXT NOT NULL,
                    item_id             TEXT NOT NULL,
                    stock               INTEGER NOT NULL DEFAULT 0 CHECK (stock >= 0),
                    demand_qty          INTEGER NOT NULL DEFAULT 0 CHECK (demand_qty >= 0),
                    unit_buy_fragments  INTEGER NOT NULL CHECK (unit_buy_fragments >= 1),
                    unit_sell_fragments INTEGER NOT NULL CHECK (unit_sell_fragments >= 1),
                    PRIMARY KEY (village_id, item_id),
                    FOREIGN KEY (village_id) REFERENCES village_state(village_id) ON DELETE CASCADE,
                    FOREIGN KEY (item_id) REFERENCES baseline_prices(item_id) ON DELETE CASCADE
                );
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

            st.execute("CREATE INDEX IF NOT EXISTS idx_vmi_stock ON village_market_items(village_id, stock);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_vmi_demand ON village_market_items(village_id, demand_qty);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_village_villagers_village ON village_villagers(village_id);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_villager_trades_villager ON villager_trades(villager_uuid);");
            st.execute("CREATE INDEX IF NOT EXISTS idx_villager_trades_village ON villager_trades(village_id);");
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

    private void createSampleOverrideIfMissing() {
        Path sampleFile = this.directory.resolve("price_overrides.example.json");
        if (Files.exists(sampleFile)) {
            return;
        }
        String sample = """
                {
                  "minecraft:bread": {
                    "base_buy_fragments": 6,
                    "base_sell_fragments": 4
                  },
                  "minecraft:iron_ingot": {
                    "base_buy_fragments": 18,
                    "base_sell_fragments": 13
                  }
                }
                """;
        try {
            Files.writeString(sampleFile, sample, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("Could not write example price override JSON at {}", sampleFile, e);
        }
    }

    public void seedAllRegisteredItems() throws SQLException {
        String sql = """
                INSERT OR IGNORE INTO baseline_prices
                    (item_id, base_buy_fragments, base_sell_fragments, source, updated_at_epoch_ms)
                VALUES (?, ?, ?, 'default', ?);
                """;

        long now = System.currentTimeMillis();
        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (var entry : BuiltInRegistries.ITEM.entrySet()) {
                ResourceLocation id = entry.getKey().location();
                Item item = entry.getValue();
                if (item == null || item == Items.AIR) {
                    continue;
                }
                long buy = arbitraryDefaultBuy(item);
                long sell = Math.max(1L, Math.round(buy * 0.75));
                ps.setString(1, id.toString());
                ps.setLong(2, buy);
                ps.setLong(3, sell);
                ps.setLong(4, now);
                ps.addBatch();
            }
            ps.executeBatch();
            conn.commit();
        } catch (SQLException e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(prevAutoCommit);
        }
    }

    public int applyJsonOverrides() throws SQLException, IOException {
        String upsertSql = """
                INSERT INTO baseline_prices
                    (item_id, base_buy_fragments, base_sell_fragments, source, updated_at_epoch_ms)
                VALUES (?, ?, ?, 'json_override', ?)
                ON CONFLICT(item_id) DO UPDATE SET
                    base_buy_fragments  = excluded.base_buy_fragments,
                    base_sell_fragments = excluded.base_sell_fragments,
                    source              = 'json_override',
                    updated_at_epoch_ms = excluded.updated_at_epoch_ms;
                """;

        int appliedCount = 0;
        long now = System.currentTimeMillis();

        try (DirectoryStream<Path> stream = Files.newDirectoryStream(this.directory, "*.json")) {
            for (Path jsonPath : stream) {
                String fileName = jsonPath.getFileName().toString();
                if (fileName.endsWith(".example.json")) {
                    continue;
                }

                JsonObject root;
                try (Reader reader = Files.newBufferedReader(jsonPath, StandardCharsets.UTF_8)) {
                    JsonElement parsed = JsonParser.parseReader(reader);
                    if (!parsed.isJsonObject()) {
                        continue;
                    }
                    root = parsed.getAsJsonObject();
                }

                boolean prevAutoCommit = conn.getAutoCommit();
                conn.setAutoCommit(false);
                try (PreparedStatement ps = conn.prepareStatement(upsertSql)) {
                    for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                        String itemId = entry.getKey();
                        ResourceLocation parsedId = ResourceLocation.tryParse(itemId);
                        if (parsedId == null || !entry.getValue().isJsonObject()) {
                            continue;
                        }
                        JsonObject obj = entry.getValue().getAsJsonObject();
                        if (!obj.has("base_buy_fragments")) {
                            continue;
                        }
                        long buy = Math.max(1L, obj.get("base_buy_fragments").getAsLong());
                        long sell = obj.has("base_sell_fragments")
                                ? Math.max(1L, obj.get("base_sell_fragments").getAsLong())
                                : Math.max(1L, Math.round(buy * 0.75));

                        ps.setString(1, parsedId.toString());
                        ps.setLong(2, buy);
                        ps.setLong(3, sell);
                        ps.setLong(4, now);
                        ps.addBatch();
                        appliedCount++;
                    }
                    ps.executeBatch();
                    conn.commit();
                } catch (SQLException e) {
                    conn.rollback();
                    throw e;
                } finally {
                    conn.setAutoCommit(prevAutoCommit);
                }
            }
        }
        return appliedCount;
    }

    @Nullable
    public BaselinePrice getBaselinePrice(ResourceLocation itemId) throws SQLException {
        String sql = "SELECT item_id, base_buy_fragments, base_sell_fragments, source FROM baseline_prices WHERE item_id = ?;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, itemId.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new BaselinePrice(
                        rs.getString("item_id"),
                        rs.getLong("base_buy_fragments"),
                        rs.getLong("base_sell_fragments"),
                        rs.getString("source")
                );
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

    public void upsertVillageItem(
            UUID villageId,
            ResourceLocation itemId,
            int stock,
            int demandQty,
            long unitBuyFragments,
            long unitSellFragments
    ) throws SQLException {
        String sql = """
                INSERT INTO village_market_items
                    (village_id, item_id, stock, demand_qty, unit_buy_fragments, unit_sell_fragments)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(village_id, item_id) DO UPDATE SET
                    stock               = excluded.stock,
                    demand_qty          = excluded.demand_qty,
                    unit_buy_fragments  = excluded.unit_buy_fragments,
                    unit_sell_fragments = excluded.unit_sell_fragments;
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villageId.toString());
            ps.setString(2, itemId.toString());
            ps.setInt(3, Math.max(0, stock));
            ps.setInt(4, Math.max(0, demandQty));
            ps.setLong(5, Math.max(1L, unitBuyFragments));
            ps.setLong(6, Math.max(1L, unitSellFragments));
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

    public List<MarketItemRow> getSellableStock(UUID villageId, int limit) throws SQLException {
        String sql = """
                SELECT item_id, stock, demand_qty, unit_buy_fragments, unit_sell_fragments
                FROM village_market_items
                WHERE village_id = ? AND stock > 0
                ORDER BY stock DESC, item_id ASC
                LIMIT ?;
                """;
        List<MarketItemRow> rows = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villageId.toString());
            ps.setInt(2, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new MarketItemRow(
                            rs.getString("item_id"),
                            rs.getInt("stock"),
                            rs.getInt("demand_qty"),
                            rs.getLong("unit_buy_fragments"),
                            rs.getLong("unit_sell_fragments")
                    ));
                }
            }
        }
        return rows;
    }

    public List<MarketItemRow> getBuyableDemand(UUID villageId, int limit) throws SQLException {
        String sql = """
                SELECT item_id, stock, demand_qty, unit_buy_fragments, unit_sell_fragments
                FROM village_market_items
                WHERE village_id = ? AND demand_qty > 0
                ORDER BY demand_qty DESC, item_id ASC
                LIMIT ?;
                """;
        List<MarketItemRow> rows = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, villageId.toString());
            ps.setInt(2, Math.max(1, limit));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.add(new MarketItemRow(
                            rs.getString("item_id"),
                            rs.getInt("stock"),
                            rs.getInt("demand_qty"),
                            rs.getLong("unit_buy_fragments"),
                            rs.getLong("unit_sell_fragments")
                    ));
                }
            }
        }
        return rows;
    }

    private static long arbitraryDefaultBuy(Item item) {
        int maxStack = Math.max(1, item.getDefaultMaxStackSize());
        if (maxStack == 1) return 45L;
        if (maxStack == 16) return 18L;
        return 6L;
    }

    @Override
    public void close() throws SQLException {
        if (!conn.isClosed()) {
            conn.close();
        }
    }
}