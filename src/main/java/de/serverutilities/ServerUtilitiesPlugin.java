package de.serverutilities;

import java.time.DayOfWeek;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class ServerUtilitiesPlugin extends JavaPlugin {
    private DataStore dataStore;
    private EconomyManager economyManager;
    private MarketManager marketManager;
    private ServerScoreboardManager scoreboardManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        ensureConfigDefaults();

        dataStore = new DataStore(this);
        economyManager = new EconomyManager(this, dataStore);
        economyManager.normalizeStoredBalances();
        marketManager = new MarketManager(this, dataStore);
        scoreboardManager = new ServerScoreboardManager(this, economyManager);

        marketManager.ensureMarketDefaults();
        BanManager bans = new BanManager(dataStore);
        TeleportRequests teleports = new TeleportRequests(this, java.time.Clock.systemUTC());
        registerCommands(bans, teleports);
        Bukkit.getPluginManager().registerEvents(teleports, this);
        Bukkit.getPluginManager().registerEvents(bans, this);
        Bukkit.getPluginManager().registerEvents(new PlayerListener(this, economyManager, scoreboardManager, bans), this);
        Bukkit.getPluginManager().registerEvents(new GuiListener(this, economyManager, marketManager, scoreboardManager), this);
        scheduleServerBankDistribution();

        for (Player player : java.util.List.copyOf(Bukkit.getOnlinePlayers())) {
            if (!bans.admit(player)) {
                continue;
            }
            economyManager.ensurePlayer(player);
            scoreboardManager.apply(player);
        }
    }

    @Override
    public void onDisable() {
        if (dataStore != null) {
            try {
                if (economyManager != null) {
                    Bukkit.getOnlinePlayers().forEach(economyManager::markSeen);
                }
            } finally {
                dataStore.close();
            }
        }
    }

    void setLanguage(String language) {
        Messages.select(language);
        getConfig().set("language", Messages.language());
        for (String name : getDescription().getCommands().keySet()) {
            var command = getCommand(name);
            command.setDescription(Messages.text("help." + name));
            command.setUsage(Messages.text("usage." + name));
        }
    }

    private void registerCommands(BanManager bans, TeleportRequests teleports) {
        PluginCommandHandler handler = new PluginCommandHandler(this, economyManager, marketManager, scoreboardManager);
        for (String command : getDescription().getCommands().keySet()) {
            var executor = switch (command) {
                case "ban", "unban", "pardon" -> bans;
                case "tpa", "tpahere", "tpaccept", "tpdeny" -> teleports;
                default -> handler;
            };
            getCommand(command).setExecutor(executor);
            getCommand(command).setTabCompleter(executor);
        }
    }

    private void scheduleServerBankDistribution() {
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (economyManager.checkWeeklyServerBankDistribution()) {
                for (Player player : Bukkit.getOnlinePlayers()) {
                    scoreboardManager.apply(player);
                }
            }
        }, 20L, 20L * 60L);
    }

    public boolean isFeatureEnabled(String key) {
        String normalized = key.endsWith("-enabled") ? key.substring(0, key.length() - "-enabled".length()) : key;
        return getConfig().getBoolean("features." + normalized, getConfig().getBoolean("settings." + key, true));
    }

    public boolean configBool(String path, boolean fallback) {
        return getConfig().getBoolean(path, fallback);
    }

    public int configInt(String path, int fallback) {
        return getConfig().getInt(path, fallback);
    }

    public double configDouble(String path, double fallback) {
        return getConfig().getDouble(path, fallback);
    }

    public String configString(String path, String fallback) {
        return getConfig().getString(path, fallback);
    }

    public DayOfWeek configDay(String path, DayOfWeek fallback) {
        try {
            return DayOfWeek.valueOf(configString(path, fallback.name()).toUpperCase().replace('-', '_'));
        } catch (IllegalArgumentException exception) {
            return fallback;
        }
    }

    private void ensureConfigDefaults() {
        FileConfiguration config = getConfig();
        config.set("features.settings-gui", null);
        config.set("commands.settings-enabled", null);
        setLanguage(config.getString("language", "de"));
        setDefault(config, "features.scoreboard", true);
        setDefault(config, "features.market", true);
        setDefault(config, "features.deaths", true);
        setDefault(config, "features.history", true);
        setDefault(config, "features.donations", true);
        setDefault(config, "features.server-bank", true);
        setDefault(config, "features.market-graphs", true);
        setDefault(config, "features.balance-graphs", true);
        setDefault(config, "features.sell-gui", true);
        setDefault(config, "features.sellall", true);
        setDefault(config, "features.direct-market-commands", true);
        setDefault(config, "features.market-search", true);

        setDefault(config, "teleport.timeout-seconds", 60);
        setDefault(config, "performance.save-delay-ticks", 100);

        setDefault(config, "scoreboard.title", "&6ServerUtilities");
        setDefault(config, "scoreboard.show-player", true);
        setDefault(config, "scoreboard.show-stats", true);
        setDefault(config, "scoreboard.show-money", true);
        setDefault(config, "scoreboard.show-deaths", true);
        setDefault(config, "scoreboard.show-community", true);
        setDefault(config, "scoreboard.show-server-bank", true);

        setDefault(config, "economy.starting-balance", 1000.0);
        setDefault(config, "economy.allow-negative-admin-withdraw", false);

        setDefault(config, "history.trade-retention-hours", 48);
        setDefault(config, "history.max-trade-entries", 100);
        setDefault(config, "history.default-command-amount", 25);
        setDefault(config, "history.balance-history-max-points", 500);

        setDefault(config, "server-bank.enabled", true);
        setDefault(config, "server-bank.first-join-deposit", 1000.0);
        setDefault(config, "server-bank.weekly.enabled", true);
        setDefault(config, "server-bank.weekly.day", "MONDAY");
        setDefault(config, "server-bank.weekly.hour", 0);
        setDefault(config, "server-bank.weekly.minute", 0);
        setDefault(config, "server-bank.weekly.timezone", "Europe/Berlin");
        setDefault(config, "server-bank.weekly.deposit-per-player-after-payout", 1000.0);
        setDefault(config, "server-bank.weekly.clear-history-after-refill", true);
        setDefault(config, "server-bank.history.max-entries", 500);
        setDefault(config, "server-bank.history.default-command-amount", 25);

        setDefault(config, "donations.enabled", true);
        setDefault(config, "donations.player-tax-percent", 10.0);
        setDefault(config, "donations.direct-server-bank-tax-percent", 0.0);
        setDefault(config, "donations.broadcast-server-bank-donations", true);
        setDefault(config, "donations.require-click-confirmation", true);

        upgradeTaxDefaults(config);
        setDefault(config, "market.price-history-max-points", 500);
        setDefault(config, "market.stabilization.enabled", true);
        setDefault(config, "market.stabilization.interval-hours", 24);
        setDefault(config, "market.stabilization.factor-percent", 10.0);
        setDefault(config, "market.gui.show-sell-tax-lore", true);

        setDefault(config, "commands.balance-enabled", true);
        setDefault(config, "commands.checkbalance-enabled", true);
        setDefault(config, "commands.checkhistory-enabled", true);
        setDefault(config, "commands.tode-enabled", true);
        setDefault(config, "commands.checktode-enabled", true);
        setDefault(config, "commands.resetmarket-enabled", true);
        setDefault(config, "commands.setmarket-enabled", true);
        setDefault(config, "commands.serverbank-enabled", true);
        saveConfig();
    }

    static void upgradeTaxDefaults(FileConfiguration config) {
        if (!config.contains("market.sell-tax-minimum", true)) {
            if (config.getDouble("market.sell-tax-percent", 10.0) == 10.0) {
                config.set("market.sell-tax-percent", 0.3);
            }
            config.set("market.sell-tax-minimum", 15.0);
        }
        if (!config.contains("market.sell-tax-percent", true)) {
            config.set("market.sell-tax-percent", 0.3);
        }
    }

    private void setDefault(FileConfiguration config, String path, Object value) {
        if (!config.isSet(path)) {
            config.set(path, value);
        }
    }
}
