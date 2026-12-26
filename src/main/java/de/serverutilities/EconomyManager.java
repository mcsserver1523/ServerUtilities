package de.serverutilities;

import static de.serverutilities.Messages.text;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

public final class EconomyManager {
    static final int INACTIVE_DAYS = 30;
    private final ServerUtilitiesPlugin plugin;
    private final DataStore dataStore;

    public EconomyManager(ServerUtilitiesPlugin plugin, DataStore dataStore) {
        this.plugin = plugin;
        this.dataStore = dataStore;
    }

    void normalizeStoredBalances() {
        var players = dataStore.players();
        boolean changed = false;
        for (UUID uuid : knownPlayers()) {
            String key = playerPath(uuid) + ".balance";
            Object raw = players.get(key);
            if (raw == null) {
                continue;
            }
            try {
                String normalized = Money.cents(new BigDecimal(raw.toString())).toPlainString();
                if (!normalized.equals(raw)) {
                    players.set(key, normalized);
                    changed = true;
                }
            } catch (NumberFormatException ignored) {
                // Leave malformed records available for the administrator to repair.
            }
        }
        if (changed) {
            dataStore.savePlayers();
        }
    }

    private BigDecimal startingBalance() {
        return Money.cents(BigDecimal.valueOf(plugin.getConfig().getDouble("economy.starting-balance", 1000.0)));
    }

    public void ensurePlayer(Player player) {
        String path = playerPath(player.getUniqueId());
        var players = dataStore.players();
        if (!players.contains(path + ".balance")) {
            BigDecimal startingBalance = startingBalance();
            players.set(path + ".balance", startingBalance.toPlainString());
            players.set(path + ".deaths", 0);
            if (serverBankEnabled()) {
                addServerBank(BigDecimal.valueOf(plugin.configDouble("server-bank.first-join-deposit", 1000.0)), text("log.join", player.getName()));
            }
            appendBalancePoint(player.getUniqueId(), startingBalance);
        }
        players.set(path + ".name", player.getName());
        players.set(path + ".payout-locked", false);
        markSeen(player);
    }

    void markSeen(Player player) {
        UUID id = player.getUniqueId();
        if (!dataStore.players().getBoolean(playerPath(id) + ".payout-locked")) {
            dataStore.players().set(playerPath(id) + ".last-seen", System.currentTimeMillis());
            dataStore.savePlayers();
        }
    }

    public double getBalance(UUID uuid) {
        return getBalanceExact(uuid).doubleValue();
    }

    public BigDecimal getBalanceExact(UUID uuid) {
        Object raw = dataStore.players().get(playerPath(uuid) + ".balance");
        if (raw == null) {
            return startingBalance();
        }
        try {
            return Money.cents(new BigDecimal(String.valueOf(raw)));
        } catch (NumberFormatException exception) {
            return startingBalance();
        }
    }

    public void setBalance(OfflinePlayer player, double value) {
        setBalance(player, BigDecimal.valueOf(value));
    }

    public void setBalance(OfflinePlayer player, BigDecimal value) {
        BigDecimal next = Money.cents(plugin.configBool("economy.allow-negative-admin-withdraw", false)
            ? value : value.max(BigDecimal.ZERO));
        dataStore.players().set(playerPath(player.getUniqueId()) + ".name", player.getName() == null ? player.getUniqueId().toString() : player.getName());
        dataStore.players().set(playerPath(player.getUniqueId()) + ".balance", next.toPlainString());
        appendBalancePoint(player.getUniqueId(), next);
        dataStore.savePlayers();
    }

    public void addBalance(OfflinePlayer player, BigDecimal amount) {
        setBalance(player, getBalanceExact(player.getUniqueId()).add(amount));
    }

    public boolean withdraw(OfflinePlayer player, BigDecimal amount) {
        BigDecimal balance = getBalanceExact(player.getUniqueId());
        if (balance.compareTo(amount) < 0) {
            return false;
        }
        setBalance(player, balance.subtract(amount));
        return true;
    }

    public boolean withdraw(Player player, double amount) {
        return withdraw(player, BigDecimal.valueOf(amount));
    }

    void settleSale(Player player, Material material, TradeQuote quote, MarketManager market) {
        addBalance(player, quote.total());
        addServerBank(quote.tax(), text("log.sale", player.getName(), quote.amount(), MarketGui.readable(material)));
        market.applyTradeMovement(material, quote);
        recordTrade(player, TradeType.SELL, material, quote.amount(), quote.unitPrice(), quote.total());
    }

    public BigDecimal getServerBank() {
        Object raw = dataStore.players().get("server-bank.balance");
        if (raw == null) {
            return BigDecimal.ZERO;
        }
        try {
            return new BigDecimal(String.valueOf(raw));
        } catch (NumberFormatException exception) {
            return BigDecimal.ZERO;
        }
    }

    public void setServerBank(BigDecimal value) {
        if (!serverBankEnabled()) {
            return;
        }
        dataStore.players().set("server-bank.balance", value.max(BigDecimal.ZERO).toPlainString());
        dataStore.savePlayers();
    }

    public void setServerBank(BigDecimal value, String reason) {
        BigDecimal current = getServerBank();
        BigDecimal next = value.max(BigDecimal.ZERO);
        if (!serverBankEnabled()) {
            return;
        }
        dataStore.players().set("server-bank.balance", next.toPlainString());
        dataStore.savePlayers();
        BigDecimal difference = next.subtract(current);
        if (difference.compareTo(BigDecimal.ZERO) > 0) {
            recordServerBankEntry("in", difference, reason);
        } else if (difference.compareTo(BigDecimal.ZERO) < 0) {
            recordServerBankEntry("out", difference.abs(), reason);
        }
    }

    public void addServerBank(BigDecimal amount) {
        addServerBank(amount, text("log.deposit"));
    }

    public void addServerBank(BigDecimal amount, String reason) {
        if (!serverBankEnabled()) {
            return;
        }
        BigDecimal value = amount.max(BigDecimal.ZERO);
        if (value.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        dataStore.players().set("server-bank.balance", getServerBank().add(value).toPlainString());
        recordServerBankEntry("in", value, reason);
    }

    public boolean withdrawServerBank(BigDecimal amount) {
        return withdrawServerBank(amount, text("log.withdraw"));
    }

    public boolean withdrawServerBank(BigDecimal amount, String reason) {
        if (!serverBankEnabled()) {
            return false;
        }
        BigDecimal current = getServerBank();
        if (current.compareTo(amount) < 0) {
            return false;
        }
        dataStore.players().set("server-bank.balance", current.subtract(amount).toPlainString());
        recordServerBankEntry("out", amount, reason);
        return true;
    }

    public List<String> getServerBankEntries(String direction) {
        return dataStore.history(DataStore.Log.BANK, direction);
    }

    public boolean checkWeeklyServerBankDistribution() {
        if (!serverBankEnabled() || !plugin.configBool("server-bank.weekly.enabled", true)) {
            return false;
        }
        ZonedDateTime now = ZonedDateTime.now(weeklyZone());
        DayOfWeek day = plugin.configDay("server-bank.weekly.day", DayOfWeek.MONDAY);
        int hour = plugin.configInt("server-bank.weekly.hour", 0);
        int minute = plugin.configInt("server-bank.weekly.minute", 0);
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
            return false;
        }
        LocalDate due = latestPayout(now, day, LocalTime.of(hour, minute));
        String last = dataStore.players().getString("server-bank.last-weekly-distribution");
        if (last == null) {
            // Establish a baseline on installation without paying for a week before installation.
            String start = dataStore.players().getString("server-bank.weekly-start");
            if (start == null) {
                start = now.toLocalDate().toString();
                dataStore.players().set("server-bank.weekly-start", start);
                dataStore.savePlayers();
            }
            if (due.toString().compareTo(start) < 0) {
                return false;
            }
        } else if (due.toString().compareTo(last) <= 0) {
            return false;
        }
        distributeServerBank(due.toString());
        return true;
    }

    static LocalDate latestPayout(ZonedDateTime now, DayOfWeek day, LocalTime time) {
        LocalDate date = now.toLocalDate().with(TemporalAdjusters.previousOrSame(day));
        return date.atTime(time).atZone(now.getZone()).isAfter(now) ? date.minusWeeks(1) : date;
    }

    long payoutInactivityDays(UUID id, long now) {
        String path = playerPath(id);
        var accounts = dataStore.players();
        // Keep the real last-seen timestamp intact. Only a successful join releases this lock.
        if (accounts.getBoolean(path + ".payout-locked") || dataStore.activeBan(id, now) != null) {
            return INACTIVE_DAYS;
        }
        long seen = accounts.getLong(path + ".last-seen");
        long days = seen <= 0 ? INACTIVE_DAYS : Duration.ofMillis(Math.max(0, now - seen)).toDays();
        if (days >= INACTIVE_DAYS && Bukkit.getPlayer(id) != null) {
            return 0;
        }
        return Math.min(days, INACTIVE_DAYS);
    }

    public void distributeServerBank(String distributionKey) {
        distributeServerBank(distributionKey, System.currentTimeMillis());
    }

    void distributeServerBank(String distributionKey, long now) {
        var accounts = dataStore.players();
        String last = accounts.getString("server-bank.last-weekly-distribution");
        if (!serverBankEnabled() || (last != null && last.compareTo(distributionKey) >= 0)) {
            return;
        }
        List<UUID> eligible = knownPlayers().stream()
            .filter(id -> accounts.contains(playerPath(id) + ".balance"))
            .filter(id -> payoutInactivityDays(id, now) < INACTIVE_DAYS)
            .toList();

        if (!eligible.isEmpty()) {
            BigDecimal count = BigDecimal.valueOf(eligible.size());
            BigDecimal deposit = BigDecimal.valueOf(plugin.configDouble("server-bank.weekly.deposit-per-player-after-payout", 1000.0))
                .max(BigDecimal.ZERO).multiply(count);
            BigDecimal total = getServerBank().add(deposit);
            BigDecimal share = total.divide(count, 2, RoundingMode.DOWN);
            if (share.signum() > 0) {
                for (UUID id : eligible) {
                    BigDecimal balance = getBalanceExact(id).add(share);
                    accounts.set(playerPath(id) + ".balance", balance.toPlainString());
                    appendBalancePoint(id, balance);
                }
            }
            // Keep any indivisible remainder in the bank. Never refill a second time.
            setServerBank(total.subtract(share.multiply(count)));
            if (plugin.configBool("server-bank.weekly.clear-history-after-refill", true)) {
                clearServerBankHistory();
            } else {
                if (deposit.signum() > 0) {
                    recordServerBankEntry("in", deposit, text("log.weeklyDeposit"));
                }
                if (share.signum() > 0) {
                    recordServerBankEntry("out", share.multiply(count), text("log.weeklyPayout"));
                }
            }
        }
        accounts.set("server-bank.last-weekly-distribution", distributionKey);
        // Persist the payout key, all credits, history and the bank remainder in one transaction.
        dataStore.commit();
    }

    public int getDeaths(UUID uuid) {
        return dataStore.players().getInt(playerPath(uuid) + ".deaths", 0);
    }

    public void addDeath(Player player) {
        String path = playerPath(player.getUniqueId()) + ".deaths";
        dataStore.players().set(path, getDeaths(player.getUniqueId()) + 1);
        dataStore.savePlayers();
    }

    public void setDeaths(OfflinePlayer player, int deaths) {
        dataStore.players().set(playerPath(player.getUniqueId()) + ".name", player.getName() == null ? player.getUniqueId().toString() : player.getName());
        dataStore.players().set(playerPath(player.getUniqueId()) + ".deaths", Math.max(0, deaths));
        dataStore.savePlayers();
    }

    public void recordTrade(Player player, TradeType type, Material material, int amount, double unitPrice, BigDecimal total) {
        if (!plugin.isFeatureEnabled("history-enabled")) {
            return;
        }
        String id = player.getUniqueId().toString();
        Instant now = Instant.now();
        String line = now + " | " + text("log.trade", text("log." + type.name()), amount,
            MarketGui.readable(material), Money.format(unitPrice), Money.format(total));
        dataStore.append(DataStore.Log.TRADE, id, now.toEpochMilli(), line, plugin.configInt("history.max-trade-entries", 100));
        dataStore.pruneTrades(id, tradeCutoff(now));
    }

    private long tradeCutoff(Instant now) {
        return now.minusSeconds(Math.max(0, plugin.configInt("history.trade-retention-hours", 48)) * 3600L).toEpochMilli();
    }

    public List<String> getHistory(OfflinePlayer player) {
        String id = player.getUniqueId().toString();
        dataStore.pruneTrades(id, tradeCutoff(Instant.now()));
        return dataStore.history(DataStore.Log.TRADE, id);
    }

    public List<PricePoint> getBalanceHistory(OfflinePlayer player, TimeRange range) {
        List<String> raw = dataStore.history(DataStore.Log.BALANCE, player.getUniqueId().toString());
        long cutoff = range == TimeRange.ALL ? Long.MIN_VALUE : System.currentTimeMillis() - range.millis();
        List<PricePoint> points = new ArrayList<>();
        for (String entry : raw) {
            String[] parts = entry.split(":", 2);
            if (parts.length != 2) {
                continue;
            }
            try {
                long time = Long.parseLong(parts[0]);
                BigDecimal balance = new BigDecimal(parts[1]);
                if (time >= cutoff) {
                    points.add(new PricePoint(time, balance.doubleValue()));
                }
            } catch (NumberFormatException ignored) {
                // Ignore hand-edited malformed entries.
            }
        }
        if (points.isEmpty()) {
            points.add(new PricePoint(System.currentTimeMillis(), getBalance(player.getUniqueId())));
        }
        return points;
    }

    private void appendBalancePoint(UUID uuid, BigDecimal balance) {
        dataStore.append(DataStore.Log.BALANCE, uuid.toString(), System.currentTimeMillis(), balance.toPlainString(),
            plugin.configInt("history.balance-history-max-points", 500));
    }

    private List<UUID> knownPlayers() {
        List<UUID> players = new ArrayList<>();
        ConfigurationSection section = dataStore.players().getConfigurationSection("players");
        if (section == null) {
            return players;
        }
        for (String key : section.getKeys(false)) {
            try {
                players.add(UUID.fromString(key));
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed hand-edited player keys.
            }
        }
        return players;
    }

    private void recordServerBankEntry(String direction, BigDecimal amount, String reason) {
        Instant now = Instant.now();
        dataStore.append(DataStore.Log.BANK, direction, now.toEpochMilli(),
            now + " | $" + Money.format(amount) + " | " + reason, plugin.configInt("server-bank.history.max-entries", 500));
    }

    private void clearServerBankHistory() {
        dataStore.clear(DataStore.Log.BANK, "in");
        dataStore.clear(DataStore.Log.BANK, "out");
    }

    private String playerPath(UUID uuid) {
        return "players." + uuid;
    }

    boolean serverBankEnabled() {
        return plugin.isFeatureEnabled("server-bank") && plugin.configBool("server-bank.enabled", true);
    }

    private ZoneId weeklyZone() {
        try {
            return ZoneId.of(plugin.configString("server-bank.weekly.timezone", "Europe/Berlin"));
        } catch (RuntimeException exception) {
            return ZoneId.of("Europe/Berlin");
        }
    }
}
