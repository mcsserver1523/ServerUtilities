package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import org.bukkit.command.Command;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LanguageTest {
    @AfterEach
    void reset() {
        Messages.select("de");
    }

    private InputStreamReader resource(String name) {
        return new InputStreamReader(getClass().getResourceAsStream("/" + name), StandardCharsets.UTF_8);
    }

    private Properties labels(String name) throws Exception {
        Properties data = new Properties();
        try (var reader = resource("lang/" + name + ".properties")) {
            data.load(reader);
        }
        return data;
    }

    @Test
    void translationsCoverMenusCommandsAndBundledMarketItems() throws Exception {
        var de = labels("de");
        var en = labels("en");
        assertEquals(de.keySet(), en.keySet());
        for (String key : en.stringPropertyNames()) {
            assertFalse(de.getProperty(key).isBlank());
            assertFalse(en.getProperty(key).isBlank());
            assertEquals(de.getProperty(key).split("%s", -1).length, en.getProperty(key).split("%s", -1).length, key);
        }
        var config = YamlConfiguration.loadConfiguration(resource("config.yml"));
        var items = labels("items_de");
        assertFalse(config.contains("features.settings-gui"));
        assertFalse(config.contains("commands.settings-enabled"));
        assertFalse(MarketGui.settingKeys().contains("settings-gui"));
        for (String key : MarketGui.settingKeys()) {
            assertTrue(en.containsKey("settings." + key), key);
        }
        for (String category : config.getConfigurationSection("market.categories").getKeys(false)) {
            assertTrue(en.containsKey("category." + category));
            for (String id : config.getConfigurationSection("market.categories." + category + ".items").getKeys(false)) {
                assertTrue(items.containsKey(id.replace("minecraft:", "")), id);
            }
        }
        for (String name : new PluginDescriptionFile(resource("plugin.yml")).getCommands().keySet()) {
            assertTrue(en.containsKey("help." + name));
            assertTrue(en.containsKey("usage." + name));
        }
    }

    @Test
    void settingsAlwaysAvailableToAdminsOnly() {
        var plugin = mock(ServerUtilitiesPlugin.class);
        var handler = new PluginCommandHandler(plugin, null, null, null);
        var player = mock(Player.class);
        var command = mock(Command.class);
        when(command.getName()).thenReturn("settings");
        try (var gui = mockStatic(MarketGui.class)) {
            handler.onCommand(player, command, "settings", new String[0]);
            gui.verifyNoInteractions();
            when(player.hasPermission("serverutilities.admin")).thenReturn(true);
            handler.onCommand(player, command, "settings", new String[0]);
            gui.verify(() -> MarketGui.openSettings(player, plugin));
        }
    }

    @Test
    void bookSwitchesLanguageAndSavesConfig() throws Exception {
        var plugin = mock(ServerUtilitiesPlugin.class, RETURNS_DEEP_STUBS);
        var config = new YamlConfiguration();
        when(plugin.getConfig()).thenReturn(config);
        when(plugin.getDescription()).thenReturn(new PluginDescriptionFile(resource("plugin.yml")));
        PluginCommand command = mock(PluginCommand.class);
        when(plugin.getCommand(anyString())).thenReturn(command);
        doCallRealMethod().when(plugin).setLanguage(anyString());
        var player = mock(Player.class);
        when(player.hasPermission("serverutilities.admin")).thenReturn(true);
        var inventory = mock(Inventory.class);
        when(inventory.getHolder()).thenReturn(new SettingsHolder());
        var click = mock(InventoryClickEvent.class);
        when(click.getWhoClicked()).thenReturn(player);
        when(click.getInventory()).thenReturn(inventory);
        when(click.getClickedInventory()).thenReturn(inventory);
        when(click.getSlot()).thenReturn(MarketGui.LANGUAGE_SLOT);
        var listener = new GuiListener(plugin, null, null, null);
        listener.onClick(click);
        assertEquals("en", config.getString("language"));
        assertEquals("Oak Log", Messages.itemName("OAK_LOG"));
        assertEquals("1,234.50", Money.format(1234.5));
        assertEquals("24 hours", TimeRange.DAY.label());
        verify(command).setDescription("Manage language and server features");
        listener.onClick(click);
        assertEquals("de", config.getString("language"));
        assertEquals("Eichenstamm", Messages.itemName("OAK_LOG"));
        assertEquals("1.234,50", Money.format(1234.5));
        assertEquals(new BigDecimal("12.50"), Money.parse("12,50"));
        assertEquals("24 Stunden", TimeRange.DAY.label());
        verify(plugin, times(2)).saveConfig();
    }
}
