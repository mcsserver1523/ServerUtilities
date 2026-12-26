package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class EconomyTest {
    private final ServerUtilitiesPlugin plugin = mock(ServerUtilitiesPlugin.class);
    private final Player admin = mock(Player.class);
    private final DataStore store = mock(DataStore.class);
    private final YamlConfiguration accounts = new YamlConfiguration();
    private final EconomyManager economy = new EconomyManager(plugin, store);
    private final PluginCommandHandler handler = new PluginCommandHandler(plugin, economy, null, mock(ServerScoreboardManager.class));

    EconomyTest() {
        when(store.players()).thenReturn(accounts);
        when(admin.getUniqueId()).thenReturn(UUID.randomUUID());
        when(admin.hasPermission("serverutilities.admin")).thenReturn(true);
        when(plugin.configBool(anyString(), eq(true))).thenReturn(true);
        when(plugin.isFeatureEnabled("donations")).thenReturn(true);
        accounts.set("players." + admin.getUniqueId() + ".balance", "10");
        accounts.set("server-bank.balance", "50");
    }

    private void run(String name, String... args) {
        Command command = mock(Command.class);
        when(command.getName()).thenReturn(name);
        handler.onCommand(admin, command, name, args);
    }

    @Test
    void truncatesBalancesInStorageIncludingOfflineAccounts() throws Exception {
        String path = "players." + admin.getUniqueId() + ".balance";
        accounts.set(path, "3463.549882");
        economy.normalizeStoredBalances();
        assertEquals("3463.54", accounts.get(path));
        verify(store).savePlayers();
        economy.normalizeStoredBalances();
        verify(store, times(1)).savePlayers();
        economy.setBalance(admin, new BigDecimal("3463.549882"));
        assertEquals("3463.54", accounts.get(path));
        economy.addBalance(admin, new BigDecimal("0.019"));
        assertEquals("3463.55", accounts.get(path));
        assertTrue(economy.withdraw(admin, new BigDecimal("0.001")));
        assertEquals("3463.54", accounts.get(path));
        economy.setBalance(admin, BigDecimal.TEN);
        var reloaded = new YamlConfiguration();
        reloaded.loadFromString(accounts.saveToString());
        assertEquals("10.00", reloaded.get(path));
    }

    @Test
    void startingBalanceAndHistoryUseCents() {
        var config = new YamlConfiguration();
        config.set("economy.starting-balance", 123.999);
        when(plugin.getConfig()).thenReturn(config);
        String path = "players." + admin.getUniqueId();
        accounts.set(path, null);
        economy.ensurePlayer(admin);
        assertEquals("123.99", accounts.get(path + ".balance"));
        String owner = admin.getUniqueId().toString();
        verify(store).append(eq(DataStore.Log.BALANCE), eq(owner),
            anyLong(), eq("123.99"), anyInt());
    }

    @Test
    void disabledBankDoesNotCreditAdminOrAcceptDonations() {
        run("serverbank", "withdraw", "20");
        run("donate", "serverkasse", "5");
        verify(admin, never()).spigot();
        assertEquals(BigDecimal.TEN.setScale(2), economy.getBalanceExact(admin.getUniqueId()));
        assertEquals(new BigDecimal("50"), economy.getServerBank());
    }

    @Test
    void disablingBankBeforeConfirmationDoesNotChargeDonor() {
        when(plugin.isFeatureEnabled("server-bank")).thenReturn(true);
        when(plugin.configBool("donations.require-click-confirmation", true)).thenReturn(false);
        run("donate", "serverkasse", "5");
        ArgumentCaptor<String> confirmation = ArgumentCaptor.forClass(String.class);
        verify(admin).performCommand(confirmation.capture());
        when(plugin.isFeatureEnabled("server-bank")).thenReturn(false);
        run("donateconfirm", confirmation.getValue().split(" ")[1]);
        assertEquals(BigDecimal.TEN.setScale(2), economy.getBalanceExact(admin.getUniqueId()));
    }

    @Test
    void unknownDonationRecipientCannotCreateAnAccount() {
        OfflinePlayer target = mock(OfflinePlayer.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer("Typo")).thenReturn(target);
            run("donate", "Typo", "5");
            run("donate", "player", "Typo", "5");
            verify(target, times(2)).hasPlayedBefore();
            verify(admin, never()).spigot();
            verify(store, never()).savePlayers();
        }
    }

    @Test
    void overdraftsRequireOptInAndCreditsPayDownDebt() {
        OfflinePlayer target = mock(OfflinePlayer.class);
        when(target.getUniqueId()).thenReturn(UUID.randomUUID());
        String path = "players." + target.getUniqueId() + ".balance";
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer("Alex")).thenReturn(target);
            accounts.set(path, "4");
            run("balance", "Alex", "withdraw", "7");
            assertEquals(BigDecimal.ZERO.setScale(2), economy.getBalanceExact(target.getUniqueId()));
            assertEquals(new BigDecimal("14").setScale(2), economy.getBalanceExact(admin.getUniqueId()));
            when(plugin.configBool("economy.allow-negative-admin-withdraw", false)).thenReturn(true);
            run("balance", "Alex", "withdraw", "7");
            economy.addBalance(target, BigDecimal.ONE);
            assertEquals(new BigDecimal("-6").setScale(2), economy.getBalanceExact(target.getUniqueId()));
            assertEquals(new BigDecimal("21").setScale(2), economy.getBalanceExact(admin.getUniqueId()));
        }
    }

    @Test
    void missedPayoutRunsOnceForLatestScheduledDate() {
        when(plugin.isFeatureEnabled("server-bank")).thenReturn(true);
        when(plugin.configDay("server-bank.weekly.day", DayOfWeek.MONDAY)).thenReturn(DayOfWeek.MONDAY);
        when(plugin.configString("server-bank.weekly.timezone", "Europe/Berlin")).thenReturn("Europe/Berlin");
        accounts.set("server-bank.last-weekly-distribution", "2020-01-06");
        accounts.set("players." + admin.getUniqueId() + ".last-seen", System.currentTimeMillis());
        when(plugin.configDouble("server-bank.weekly.deposit-per-player-after-payout", 1000.0)).thenReturn(1000.0);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getOfflinePlayer(admin.getUniqueId())).thenReturn(admin);
            assertTrue(economy.checkWeeklyServerBankDistribution());
            assertFalse(economy.checkWeeklyServerBankDistribution());
            assertEquals(1060, economy.getBalance(admin.getUniqueId()));
        }
        var now = ZonedDateTime.parse("2026-12-21T11:59:00+01:00[Europe/Berlin]");
        assertEquals(now.toLocalDate().minusWeeks(1), EconomyManager.latestPayout(now, DayOfWeek.MONDAY, LocalTime.NOON));
        assertEquals(now.toLocalDate(), EconomyManager.latestPayout(now.plusMinutes(2), DayOfWeek.MONDAY, LocalTime.NOON));
    }
}
