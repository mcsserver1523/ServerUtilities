package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseTest {
    @TempDir Path folder;
    final ServerUtilitiesPlugin plugin = mock(ServerUtilitiesPlugin.class, RETURNS_DEEP_STUBS);
    final UUID id = UUID.randomUUID();
    final String account = "players." + id;
    final long now = System.currentTimeMillis();

    @BeforeEach
    void setup() {
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("SQLiteTest"));
        when(plugin.isFeatureEnabled("server-bank")).thenReturn(true);
        when(plugin.configBool("server-bank.enabled", true)).thenReturn(true);
        when(plugin.configDouble("server-bank.weekly.deposit-per-player-after-payout", 1000)).thenReturn(1000.0);
    }

    @Test
    void importsAllYamlOnceAndRetainsUpdatedRowsOnRestart() throws Exception {
        var old = new YamlConfiguration();
        old.set(account + ".name", "Steve");
        old.set(account + ".balance", "3463.549882");
        old.set(account + ".deaths", 2);
        old.set("server-bank.balance", "23.501");
        old.set("server-bank.last-weekly-distribution", "2026-01-05");
        String entry = Instant.ofEpochMilli(now) + " | A player's purchase";
        old.set("server-bank.history.in", List.of(entry));
        old.save(folder.resolve("players.yml").toFile());
        var history = new YamlConfiguration();
        history.set(account + ".entries", List.of(entry, "2024-01-01T10:00:00Z | Sale"));
        history.set(account + ".balance-history", List.of("123:100.00", "456:3463.54"));
        history.save(folder.resolve("history.yml").toFile());
        var prices = new YamlConfiguration();
        prices.set("items.STONE.current", 0.12);
        prices.set("items.STONE.last-stabilized", now);
        prices.set("items.STONE.history", List.of("100:0.11", "101:0.12"));
        prices.save(folder.resolve("prices.yml").toFile());
        when(plugin.getServer().getOfflinePlayer(id).getLastSeen()).thenReturn(now);

        try (DataStore store = new DataStore(plugin)) {
            assertEquals("3463.54", store.players().getString(account + ".balance"));
            assertEquals(now, store.players().getLong(account + ".last-seen"));
            assertEquals(List.of(entry), store.history(DataStore.Log.BANK, "in"));
            assertEquals("23.501", store.players().getString("server-bank.balance"));
            assertEquals("2026-01-05", store.players().getString("server-bank.last-weekly-distribution"));
            assertEquals(0.12, store.prices().getDouble("items.STONE.current"));
            assertEquals(now, store.prices().getLong("items.STONE.last-stabilized"));
            assertEquals(entry, store.history(DataStore.Log.TRADE, id.toString()).getFirst());
            store.pruneTrades(id.toString(), now - 1);
            store.append(DataStore.Log.PRICE, "STONE", 102, "0.13", 2);
            store.players().set(account + ".balance", "750.00");
            store.prices().set("items.STONE.current", 0.13);
        }
        try (DataStore store = new DataStore(plugin)) {
            assertEquals("750.00", store.players().getString(account + ".balance"));
            assertEquals(2, store.players().getInt(account + ".deaths"));
            assertEquals("Steve", store.players().getString(account + ".name"));
            assertEquals(List.of(entry), store.history(DataStore.Log.TRADE, id.toString()));
            assertEquals(List.of("123:100.00", "456:3463.54"), store.history(DataStore.Log.BALANCE, id.toString()));
            assertEquals(List.of("101:0.12", "102:0.13"), store.history(DataStore.Log.PRICE, "STONE"));
            assertEquals(0.13, store.prices().getDouble("items.STONE.current"));
        }
        assertTrue(Files.readString(folder.resolve("players.yml")).contains("3463.549882"));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("database.db"));
             var statement = db.createStatement(); var rows = statement.executeQuery("SELECT balance FROM players")) {
            assertTrue(rows.next());
            assertEquals("750.00", rows.getString(1));
            assertFalse(rows.next());
        }
    }

    @Test
    void failedImportDoesNotMarkDatabaseAsMigrated() throws Exception {
        Files.writeString(folder.resolve("history.yml"), "players: [");
        assertThrows(IllegalStateException.class, () -> new DataStore(plugin));
        Files.writeString(folder.resolve("history.yml"), "players: {}");
        Files.writeString(folder.resolve("players.yml"), "server-bank:\n  balance: '56.78'\n");
        try (var store = new DataStore(plugin)) {
            assertEquals("56.78", store.players().getString("server-bank.balance"));
        }
    }

    @Test
    void payoutIncludesWeeklyContributionOnlyForActivePlayersAndCarriesRemainder() {
        UUID recent = UUID.randomUUID();
        UUID online = UUID.randomUUID();
        long cutoff = now - Duration.ofDays(30).toMillis();
        try (var bukkit = mockStatic(Bukkit.class); var store = new DataStore(plugin)) {
            var economy = new EconomyManager(plugin, store);
            for (UUID uuid : List.of(id, recent, online)) {
                store.players().set("players." + uuid + ".balance", "10.00");
            }
            store.players().set(account + ".last-seen", cutoff);
            store.players().set("players." + recent + ".last-seen", cutoff + 1);
            store.players().set("players." + online + ".last-seen", cutoff - 1);
            Player connected = mock(Player.class);
            bukkit.when(() -> Bukkit.getPlayer(online)).thenReturn(connected);
            economy.setServerBank(new BigDecimal("51.01"));
            economy.distributeServerBank("2026-01-05", now);
            assertEquals(10, economy.getBalance(id));
            assertEquals(1035.50, economy.getBalance(recent));
            assertEquals(1035.50, economy.getBalance(online));
            assertEquals(new BigDecimal("0.01"), economy.getServerBank());
        }
        try (var store = new DataStore(plugin)) {
            var economy = new EconomyManager(plugin, store);
            economy.distributeServerBank("2026-01-05", now);
            assertEquals(1035.50, economy.getBalance(recent));
            assertEquals(new BigDecimal("0.01"), economy.getServerBank());
            assertEquals(1, store.history(DataStore.Log.BALANCE, recent.toString()).size());
        }
    }

    @Test
    void timedBanExpiresAcrossRestartButPayoutClockWaitsForJoin() {
        long issued = now - Duration.ofDays(2).toMillis();
        long expires = issued + Duration.ofDays(1).toMillis();
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("Steve");
        try (var store = new DataStore(plugin)) {
            store.players().set(account + ".balance", "75.00");
            store.players().set(account + ".last-seen", issued);
            store.ban(id, PlayerBan.create("Griefing", 1, issued), issued, "Moderator");
            var economy = new EconomyManager(plugin, store);
            assertEquals(30, economy.payoutInactivityDays(id, issued));
            assertEquals(30, economy.payoutInactivityDays(id, expires - 1));
        }
        try (var store = new DataStore(plugin)) {
            assertEquals("Griefing", store.activeBan(id, expires - 1).reason());
            assertNull(store.activeBan(id, expires));
            var economy = new EconomyManager(plugin, store);
            assertEquals(30, economy.payoutInactivityDays(id, now));
            economy.addBalance(player, BigDecimal.TEN);
            assertEquals(30, economy.payoutInactivityDays(id, now));
            assertTrue(new BanManager(store).admit(player));
            economy.ensurePlayer(player);
            assertEquals(0, economy.payoutInactivityDays(id, System.currentTimeMillis()));
        }
        try (var store = new DataStore(plugin)) {
            assertNull(store.activeBan(id, issued));
            assertEquals("85.00", store.players().getString(account + ".balance"));
            assertFalse(store.players().getBoolean(account + ".payout-locked"));
        }
    }

    @Test
    void newInstallPersistsGraphAndTradeUpdatesWithoutCreatingLegacyFiles() {
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("Alex");
        when(plugin.isFeatureEnabled("history-enabled")).thenReturn(true);
        when(plugin.configInt("history.trade-retention-hours", 48)).thenReturn(48);
        when(plugin.configInt("history.balance-history-max-points", 500)).thenReturn(2);
        try (var store = new DataStore(plugin)) {
            var economy = new EconomyManager(plugin, store);
            economy.ensurePlayer(player);
            economy.setBalance(player, new BigDecimal("45.67"));
            economy.setBalance(player, new BigDecimal("50.89"));
            economy.addDeath(player);
            economy.recordTrade(player, TradeType.BUY, org.bukkit.Material.STONE, 2, 0.1, new BigDecimal("0.20"));
            var market = new MarketManager(plugin, store);
            market.applyTradeMovement(org.bukkit.Material.STONE,
                new TradeQuote(2, new BigDecimal("0.20"), BigDecimal.ZERO, 0.12));
        }
        for (String file : List.of("history.yml", "prices.yml", "players.yml")) {
            assertFalse(Files.exists(folder.resolve(file)));
        }
        try (var store = new DataStore(plugin)) {
            var economy = new EconomyManager(plugin, store);
            assertEquals(1, economy.getDeaths(id));
            assertEquals(1, economy.getHistory(player).size());
            assertEquals(List.of(45.67, 50.89), economy.getBalanceHistory(player, TimeRange.ALL)
                .stream().map(PricePoint::price).toList());
            assertEquals(0.12, store.prices().getDouble("items.STONE.current"));
            assertTrue(store.history(DataStore.Log.PRICE, "STONE").getFirst().endsWith(":0.12"));
        }
    }

    @Test
    void bannedPlayerStaysIneligibleUntilSuccessfulReturnEvenAcrossRestarts() {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn("Alex");
        try (var store = new DataStore(plugin)) {
            store.players().set(account + ".balance", "10.00");
            store.players().set(account + ".last-seen", now);
            store.players().set("server-bank.balance", "50");
            store.ban(id, PlayerBan.create("O'Brien", 0, now), now, "Admin");
            new EconomyManager(plugin, store).markSeen(player);
        }
        try (var store = new DataStore(plugin)) {
            var economy = new EconomyManager(plugin, store);
            var bans = new BanManager(store);
            var event = mock(AsyncPlayerPreLoginEvent.class);
            when(event.getUniqueId()).thenReturn(id);
            bans.onLogin(event);
            verify(event).disallow(eq(AsyncPlayerPreLoginEvent.Result.KICK_BANNED),
                eq(Component.text("You are banned. Reason: \"O'Brien\"\nThis ban is permanent. If you believe this was a mistake, please contact a staff member.")));
            economy.distributeServerBank("2026-01-05", now);
            assertEquals(50, economy.getServerBank().doubleValue());
            assertTrue(store.unban(id));
            economy.distributeServerBank("2026-01-12", now + Duration.ofDays(7).toMillis());
            assertEquals(10, economy.getBalance(id));
        }
        try (var store = new DataStore(plugin)) {
            var economy = new EconomyManager(plugin, store);
            assertTrue(new BanManager(store).admit(player));
            economy.ensurePlayer(player);
            economy.distributeServerBank("2026-01-19", now + Duration.ofDays(14).toMillis());
            assertEquals(1060, economy.getBalance(id));
        }
    }
}
