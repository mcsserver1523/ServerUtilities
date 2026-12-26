package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SettingsCommandTest {
    private final ServerUtilitiesPlugin plugin = mock(ServerUtilitiesPlugin.class, RETURNS_DEEP_STUBS);
    private final CommandSender sender = mock(CommandSender.class);
    private final Command command = mock(Command.class);
    private final MarketManager market = mock(MarketManager.class);
    private final PluginCommandHandler handler = new PluginCommandHandler(plugin, null, market, mock(ServerScoreboardManager.class));
    private final YamlConfiguration config = new YamlConfiguration();

    @BeforeEach
    void setup() throws Exception {
        var defaults = YamlConfiguration.loadConfiguration(
            new InputStreamReader(getClass().getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));
        config.loadFromString(defaults.saveToString());
        config.setDefaults(defaults);
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.configDouble(anyString(), anyDouble())).thenCallRealMethod();
        when(sender.hasPermission("serverutilities.admin")).thenReturn(true);
        when(command.getName()).thenReturn("settings");
    }

    private void run(String... args) {
        handler.onCommand(sender, command, "settings", args);
    }

    @Test
    void liveLimitCommandsClampStoredPricesAndAllowZero() {
        var prices = mock(DataStore.class);
        var data = new YamlConfiguration();
        when(prices.prices()).thenReturn(data);
        var manager = spy(new MarketManager(plugin, prices));
        var diamond = org.bukkit.Material.DIAMOND;
        doReturn(100.0).when(manager).calculateBasePrice(diamond);
        String path = "items.DIAMOND.current";
        run("minpricepercent", "25");
        run("maxpricepercent", "400");
        data.set(path, 1.0);
        assertEquals(25, manager.getPrice(diamond));
        assertEquals(25, data.getDouble(path));
        data.set(path, 999.0);
        assertEquals(400, manager.getPrice(diamond));
        assertEquals(400, data.getDouble(path));
        run("market.min-price-percent", "0");
        run("market.max-price-percent", "0");
        data.set(path, 1.0);
        assertEquals(1, manager.getPrice(diamond));
        data.set(path, 9999.0);
        assertEquals(9999, manager.getPrice(diamond));
        run("minpricepercent", "101");
        run("maxpricepercent", "99");
        verify(plugin, times(4)).saveConfig();
    }

    @Test
    void commandsPersistAndApplyToNewQuotesImmediately() {
        var prices = mock(DataStore.class);
        var data = new YamlConfiguration();
        data.set("items.DIAMOND.current", 100.0);
        when(prices.prices()).thenReturn(data);
        var manager = spy(new MarketManager(plugin, prices));
        doReturn(100.0).when(manager).calculateBasePrice(org.bukkit.Material.DIAMOND);
        config.set("market.price-change-percent-per-stack", 0.0);
        run("taxpercent", "0.3");
        run("taxminimum", "15");
        assertEquals(0.3, config.getDouble("market.sell-tax-percent"));
        assertEquals(15, config.getDouble("market.sell-tax-minimum"));
        assertEquals(85, manager.quote(org.bukkit.Material.DIAMOND, TradeType.SELL, 1).total().doubleValue());
        assertEquals(18, manager.quote(org.bukkit.Material.DIAMOND, TradeType.SELL, 60).tax().doubleValue());
        assertEquals(0, manager.quote(org.bukkit.Material.DIAMOND, TradeType.BUY, 1).tax().signum());
        run("taxminimum", "0");
        assertEquals(0.30, manager.quote(org.bukkit.Material.DIAMOND, TradeType.SELL, 1).tax().doubleValue());
        verify(plugin, times(3)).saveConfig();
    }

    @Test
    void allEditableOptionsAreExposedAndValidated() {
        var keys = SettingsCommand.options(config);
        for (String path : config.getKeys(true)) {
            if (!config.isConfigurationSection(path) && !path.equals("market.balance-version")) {
                assertTrue(keys.containsKey(path), path);
            }
        }
        run("market", "off");
        run("scoreboard.title", "&bMy", "Server");
        run("server-bank.weekly.hour", "16");
        run("market.categories.mining.items.minecraft:diamond", "200");
        assertFalse(config.getBoolean("features.market"));
        assertEquals("&bMy Server", config.getString("scoreboard.title"));
        assertEquals(16, config.getInt("server-bank.weekly.hour"));
        assertEquals(200, config.getInt("market.categories.mining.items.minecraft:diamond"));
        verify(market).reloadMarketCache();
        verify(plugin, times(4)).saveConfig();
        assertTrue(handler.onTabComplete(sender, command, "settings", new String[]{"tax"}).containsAll(List.of("taxpercent","taxminimum")));
    }

    @Test
    void invalidAndUnauthorizedChangesDoNotSave() {
        run("taxpercent", "101");
        run("taxminimum", "-1");
        run("taxpercent", "NaN");
        run("taxpercent", "1e999");
        run("server-bank.weekly.minute", "60");
        run("server-bank.weekly.timezone", "Nowhere");
        run("market", "maybe");
        run("features.settings-gui", "off");
        run("market.balance-version", "1");
        run("taxminimum");
        when(sender.hasPermission("serverutilities.admin")).thenReturn(false);
        run("taxminimum", "4");
        assertTrue(handler.onTabComplete(sender, command, "settings", new String[]{""}).isEmpty());
        verify(plugin, never()).saveConfig();
    }

    @Test
    void migrationUpdatesOldDefaultAndPreservesIntentionalOverrides() {
        config.set("market.sell-tax-minimum", null);
        config.set("market.sell-tax-percent", 10.0);
        ServerUtilitiesPlugin.upgradeTaxDefaults(config);
        assertEquals(0.3, config.getDouble("market.sell-tax-percent"));
        assertEquals(15, config.getDouble("market.sell-tax-minimum"));
        config.set("market.sell-tax-percent", 10.0);
        ServerUtilitiesPlugin.upgradeTaxDefaults(config);
        assertEquals(10, config.getDouble("market.sell-tax-percent"));
        config.set("market.sell-tax-minimum", null);
        config.set("market.sell-tax-percent", 2.0);
        ServerUtilitiesPlugin.upgradeTaxDefaults(config);
        assertEquals(2, config.getDouble("market.sell-tax-percent"));
    }

    @Test
    void mixedBasketPaysOneMinimumWithNoRoundingLoss() {
        Map<String, TradeQuote> basket = new LinkedHashMap<>();
        for (int price : new int[]{2, 20, 33}) {
            basket.put(String.valueOf(price), TradeQuote.calculate(TradeType.SELL, 1, price, 0.01, 0, 0.003));
        }
        TradeQuote.applyBasketMinimum(basket, BigDecimal.valueOf(15));
        assertEquals(0, BigDecimal.valueOf(15).compareTo(basket.values().stream().map(TradeQuote::tax).reduce(BigDecimal.ZERO, BigDecimal::add)));
        assertEquals(0, BigDecimal.valueOf(40).compareTo(basket.values().stream().map(TradeQuote::total).reduce(BigDecimal.ZERO, BigDecimal::add)));
        assertTrue(basket.values().stream().allMatch(q -> q.total().signum() > 0));
        var cheap = new LinkedHashMap<String, TradeQuote>();
        cheap.put("stone", TradeQuote.calculate(TradeType.SELL, 1, 0.01, 0.01, 0, 0.003));
        TradeQuote.applyBasketMinimum(cheap, BigDecimal.valueOf(15));
        TradeQuote.roundBasketPayouts(cheap);
        assertEquals(new BigDecimal("0.01"), cheap.get("stone").total());
        assertEquals(0, cheap.get("stone").tax().signum());
    }
}
