package de.serverutilities;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

public final class DataStore implements AutoCloseable {
    enum Log {
        TRADE("trade_history"), BALANCE("balance_history"), PRICE("price_history"), BANK("bank_history");
        final String table;
        Log(String table) { this.table = table; }
    }

    // Cache current values only. History is queried by owner from indexed SQLite tables.
    private static final class State extends MemoryConfiguration {
        final Set<String> dirty = new HashSet<>();

        @Override
        public void set(String path, Object value) {
            super.set(path, value);
            dirty.add(path.substring(0, path.lastIndexOf('.')));
        }
    }

    private final State players = new State();
    private final State prices = new State();
    private final Map<UUID, PlayerBan> bans = new ConcurrentHashMap<>();
    private final List<Sqlite.Update> pending = new ArrayList<>();
    private final ServerUtilitiesPlugin plugin;
    private final Sqlite db;
    private boolean queued;
    private boolean loading = true;

    public DataStore(ServerUtilitiesPlugin plugin) {
        this.plugin = plugin;
        File folder = plugin.getDataFolder();
        db = new Sqlite(folder.toPath().resolve("database.db"), plugin.getLogger());
        try {
            initialize(folder);
            loading = false;
        } catch (RuntimeException e) {
            db.close();
            throw e;
        }
    }

    private void initialize(File folder) {
        update("CREATE TABLE IF NOT EXISTS metadata (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
        update("CREATE TABLE IF NOT EXISTS players (uuid TEXT PRIMARY KEY, name TEXT, balance TEXT, deaths INTEGER NOT NULL, last_seen INTEGER, payout_locked INTEGER NOT NULL)");
        update("CREATE TABLE IF NOT EXISTS market_prices (material TEXT PRIMARY KEY, current REAL NOT NULL, stabilized INTEGER)");
        update("CREATE TABLE IF NOT EXISTS server_bank (id INTEGER PRIMARY KEY CHECK(id=1), balance TEXT NOT NULL, last_payout TEXT, weekly_start TEXT)");
        update("CREATE TABLE IF NOT EXISTS bans (uuid TEXT PRIMARY KEY, reason TEXT NOT NULL, expires INTEGER NOT NULL, issued INTEGER NOT NULL, issuer TEXT NOT NULL)");
        for (Log log : Log.values()) {
            update("CREATE TABLE IF NOT EXISTS " + log.table + " (id INTEGER PRIMARY KEY, owner TEXT NOT NULL, time INTEGER NOT NULL, value TEXT NOT NULL)");
            update("CREATE INDEX IF NOT EXISTS " + log.table + "_owner ON " + log.table + "(owner, id)");
        }
        flush(true);
        List<String> imported = new ArrayList<>();
        db.query("SELECT value FROM metadata WHERE key='yaml_imported'", r -> imported.add(r.getString(1)));
        if (imported.isEmpty()) {
            importYaml(folder);
            update("INSERT INTO metadata VALUES('yaml_imported','1')");
            flush(true);
        } else {
            db.query("SELECT * FROM players", r -> {
                String path = "players." + r.getString("uuid");
                players.set(path + ".name", r.getString("name"));
                players.set(path + ".balance", r.getString("balance"));
                players.set(path + ".deaths", r.getInt("deaths"));
                players.set(path + ".last-seen", r.getObject("last_seen"));
                players.set(path + ".payout-locked", r.getBoolean("payout_locked"));
            });
            db.query("SELECT * FROM server_bank", r -> {
                players.set("server-bank.balance", r.getString("balance"));
                players.set("server-bank.last-weekly-distribution", r.getString("last_payout"));
                players.set("server-bank.weekly-start", r.getString("weekly_start"));
            });
            db.query("SELECT * FROM market_prices", r -> {
                String path = "items." + r.getString("material");
                prices.set(path + ".current", r.getDouble("current"));
                prices.set(path + ".last-stabilized", r.getObject("stabilized"));
            });
            players.dirty.clear();
            prices.dirty.clear();
        }
        db.query("SELECT * FROM bans", r -> bans.put(UUID.fromString(r.getString("uuid")),
            new PlayerBan(r.getString("reason"), r.getLong("expires"))));
    }

    private static YamlConfiguration legacy(File folder, String name) {
        File file = new File(folder, name);
        var config = new YamlConfiguration();
        if (file.exists()) {
            try {
                config.load(file);
            } catch (IOException | InvalidConfigurationException ex) {
                throw new IllegalStateException("Cannot import " + file, ex);
            }
        }
        return config;
    }

    private static Set<String> keys(ConfigurationSection config, String path) {
        ConfigurationSection section = config.getConfigurationSection(path);
        return section == null ? Set.of() : section.getKeys(false);
    }

    private void importYaml(File folder) {
        var accounts = legacy(folder, "players.yml");
        var history = legacy(folder, "history.yml");
        var market = legacy(folder, "prices.yml");
        MarketManager.upgradeMarket(plugin.getConfig(), market);
        for (String id : keys(accounts, "players")) {
            UUID uuid = UUID.fromString(id);
            String path = "players." + id;
            players.set(path + ".name", accounts.getString(path + ".name"));
            String balance = accounts.getString(path + ".balance");
            if (balance != null) {
                players.set(path + ".balance", Money.cents(new BigDecimal(balance)).toPlainString());
            }
            players.set(path + ".deaths", accounts.getInt(path + ".deaths"));
            long seen = accounts.getLong(path + ".last-seen");
            if (seen <= 0) {
                seen = plugin.getServer().getOfflinePlayer(uuid).getLastSeen();
            }
            players.set(path + ".last-seen", seen);
        }
        for (String id : keys(history, "players")) {
            String path = "players." + id;
            if (!players.contains(path + ".name") && history.isString(path + ".name")) {
                players.set(path + ".name", history.getString(path + ".name"));
            }
            importPoints(Log.BALANCE, id, history.getStringList(path + ".balance-history"));
            importLines(Log.TRADE, id, history.getStringList(path + ".entries"));
        }
        for (String material : keys(market, "items")) {
            String path = "items." + material;
            if (market.contains(path + ".current")) {
                prices.set(path + ".current", market.getDouble(path + ".current"));
                prices.set(path + ".last-stabilized", market.get(path + ".last-stabilized"));
            }
            importPoints(Log.PRICE, material, market.getStringList(path + ".history"));
        }
        for (String key : List.of("balance", "last-weekly-distribution", "weekly-start")) {
            players.set("server-bank." + key, accounts.getString("server-bank." + key));
        }
        for (String direction : List.of("in", "out")) {
            importLines(Log.BANK, direction, accounts.getStringList("server-bank.history." + direction));
        }
    }

    private void importPoints(Log log, String owner, List<String> points) {
        for (String point : points) {
            String[] parts = point.split(":", 2);
            if (parts.length == 2) {
                try {
                    append(log, owner, Long.parseLong(parts[0]), parts[1], 0);
                } catch (NumberFormatException ignored) {
                    plugin.getLogger().warning("Skipping an invalid " + log.table + " timestamp for " + owner);
                }
            }
        }
    }

    private void importLines(Log log, String owner, List<String> lines) {
        for (String line : lines.reversed()) {
            long time = 0;
            try {
                time = Instant.parse(line.split(" ", 2)[0]).toEpochMilli();
            } catch (java.time.format.DateTimeParseException ignored) {
                // Preserve older lines even when they have no parseable timestamp.
            }
            append(log, owner, time, line, 0);
        }
    }

    public MemoryConfiguration players() { return players; }
    public MemoryConfiguration prices() { return prices; }

    private void update(String sql, Object... values) {
        pending.add(new Sqlite.Update(sql, values));
    }

    void append(Log log, String owner, long time, String value, int limit) {
        update("INSERT INTO " + log.table + "(owner,time,value) VALUES(?,?,?)", owner, time, value);
        if (limit > 0) {
            update("DELETE FROM " + log.table + " WHERE owner=? AND id <= (SELECT id FROM " + log.table
                + " WHERE owner=? ORDER BY id DESC LIMIT 1 OFFSET ?)", owner, owner, limit);
        }
        scheduleSave();
    }

    void pruneTrades(String owner, long cutoff) {
        update("DELETE FROM trade_history WHERE owner=? AND time < ?", owner, cutoff);
        scheduleSave();
    }

    void clear(Log log, String owner) {
        update("DELETE FROM " + log.table + " WHERE owner=?", owner);
        scheduleSave();
    }

    List<String> history(Log log, String owner) {
        flush(false);
        boolean points = log == Log.PRICE || log == Log.BALANCE;
        List<String> result = new ArrayList<>();
        db.query("SELECT time,value FROM " + log.table + " WHERE owner=? ORDER BY id " + (points ? "ASC" : "DESC"),
            r -> result.add(points ? r.getLong(1) + ":" + r.getString(2) : r.getString(2)), owner);
        return result;
    }

    public void savePlayers() { scheduleSave(); }
    public void savePrices() { scheduleSave(); }

    private void scheduleSave() {
        if (loading || queued || !plugin.isEnabled()) {
            return;
        }
        queued = true;
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            queued = false;
            flush(false);
        }, Math.max(1L, plugin.configInt("performance.save-delay-ticks", 100)));
    }

    private void flush(boolean wait) {
        for (String path : players.dirty) {
            if (path.equals("server-bank")) {
                update("INSERT OR REPLACE INTO server_bank VALUES(1,?,?,?)",
                    players.getString(path + ".balance", "0"), players.getString(path + ".last-weekly-distribution"),
                    players.getString(path + ".weekly-start"));
            } else {
                update("INSERT OR REPLACE INTO players VALUES(?,?,?,?,?,?)", path.substring("players.".length()),
                    players.getString(path + ".name"), players.getString(path + ".balance"), players.getInt(path + ".deaths"),
                    players.get(path + ".last-seen"), players.getBoolean(path + ".payout-locked") ? 1 : 0);
            }
        }
        for (String path : prices.dirty) {
            update("INSERT OR REPLACE INTO market_prices VALUES(?,?,?)", path.substring("items.".length()),
                prices.getDouble(path + ".current"), prices.get(path + ".last-stabilized"));
        }
        // The worker retains failed batches. Hand off ownership once to avoid duplicate history rows.
        var batch = List.copyOf(pending);
        pending.clear();
        players.dirty.clear();
        prices.dirty.clear();
        db.write(batch, wait);
    }

    PlayerBan activeBan(UUID uuid, long now) {
        PlayerBan ban = bans.get(uuid);
        return ban != null && ban.active(now) ? ban : null;
    }

    List<String> bannedPlayers(long now) {
        return bans.entrySet().stream()
            .filter(entry -> entry.getValue().active(now))
            .map(entry -> players.getString("players." + entry.getKey() + ".name", entry.getKey().toString()))
            .toList();
    }

    void ban(UUID uuid, PlayerBan ban, long issued, String issuer) {
        update("INSERT OR REPLACE INTO bans VALUES(?,?,?,?,?)", uuid.toString(), ban.reason(), ban.expires(), issued, issuer);
        players.set("players." + uuid + ".payout-locked", true);
        bans.put(uuid, ban);
        flush(true);
    }

    boolean unban(UUID uuid) {
        if (!bans.containsKey(uuid)) {
            return false;
        }
        update("DELETE FROM bans WHERE uuid=?", uuid.toString());
        flush(true);
        bans.remove(uuid);
        return true;
    }

    void commit() { flush(true); }

    @Override
    public void close() {
        try {
            flush(true);
        } finally {
            db.close();
        }
    }
}
