package de.serverutilities;

import static de.serverutilities.Messages.text;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;

final class SettingsCommand {
    private static final int PAGE_SIZE = 8;
    private static final Map<String, String> SHORTCUTS = Map.of(
        "market.min-price-percent", "minpricepercent",
        "market.max-price-percent", "maxpricepercent",
        "market.sell-tax-percent", "taxpercent",
        "market.sell-tax-minimum", "taxminimum",
        "scoreboard.title", "scoreboardtitle"
    );
    private final ServerUtilitiesPlugin plugin;
    private final MarketManager market;
    private final ServerScoreboardManager scoreboard;

    SettingsCommand(ServerUtilitiesPlugin plugin, MarketManager market, ServerScoreboardManager scoreboard) {
        this.plugin = plugin;
        this.market = market;
        this.scoreboard = scoreboard;
    }

    // Use the bundled schema for types, including when a server owner used 15 instead of 15.0.
    static Map<String, String> options(FileConfiguration config) {
        var schema = config.getDefaults();
        Map<String, String> options = new TreeMap<>();
        for (String path : schema.getKeys(true)) {
            if (schema.isConfigurationSection(path) || path.startsWith("settings.")
                    || path.equals("market.balance-version") || path.contains(".items.")) {
                continue;
            }
            options.put(path, path);
            if (path.startsWith("features.")) {
                String feature = path.substring("features.".length());
                options.put(feature, path);
                options.put(feature.replace("-", ""), path);
                if (schema.contains("settings." + feature + "-enabled")) {
                    options.put("settings." + feature + "-enabled", path);
                }
            }
            options.put(path.replaceAll("[._-]", ""), path);
        }
        // Only offer listed items. Removed defaults must not reappear via Bukkit's fallback configuration.
        for (String path : config.getKeys(true)) {
            if (path.startsWith("market.categories.") && path.contains(".items.minecraft:") && config.isInt(path)) {
                options.put(path, path);
            }
        }
        SHORTCUTS.forEach((path, alias) -> options.put(alias, path));
        return options;
    }

    void execute(CommandSender sender, String[] args) {
        FileConfiguration config = plugin.getConfig();
        var options = options(config);
        String key = args[0].toLowerCase(Locale.ROOT);
        if (key.equals("list") || key.equals("help")) {
            list(sender, options, args);
            return;
        }
        String path = options.get(key);
        if (path == null) {
            sender.sendMessage(ChatColor.RED + text("settings.unknown"));
            return;
        }
        if (args.length > 1) {
            String input = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim();
            Object value;
            try {
                value = parse(path, config.getDefaults().get(path, config.get(path)), input);
            } catch (IllegalArgumentException | DateTimeException ex) {
                sender.sendMessage(ChatColor.RED + text("settings.invalid", key, config.get(path)));
                return;
            }
            if (path.equals("language")) {
                plugin.setLanguage((String) value);
            } else {
                config.set(path, value);
            }
            plugin.saveConfig();
            if (path.contains(".items.")) {
                market.reloadMarketCache();
            }
            if (path.equals("language") || path.startsWith("scoreboard.") || path.startsWith("features.")) {
                plugin.getServer().getOnlinePlayers().forEach(scoreboard::apply);
            }
        }
        sender.sendMessage(ChatColor.GREEN + text("settings.changed", key, config.get(path)));
    }

    static Object parse(String path, Object type, String input) {
        if (input.isBlank()) {
            throw new IllegalArgumentException();
        }
        if (type instanceof Boolean) {
            return switch (input.toLowerCase(Locale.ROOT)) {
                case "true", "on", "an" -> true;
                case "false", "off", "aus" -> false;
                default -> throw new IllegalArgumentException();
            };
        }
        if (type instanceof Integer) {
            int value = Integer.parseInt(input);
            int max = switch (path) {
                case "server-bank.weekly.hour" -> 23;
                case "server-bank.weekly.minute" -> 59;
                default -> Integer.MAX_VALUE;
            };
            boolean positive = path.equals("teleport.timeout-seconds")
                || path.endsWith("interval-hours") || path.endsWith("default-command-amount")
                || path.contains(".items.") || path.endsWith("save-delay-ticks");
            if (value < (positive ? 1 : 0) || value > max) {
                throw new IllegalArgumentException();
            }
            return value;
        }
        if (type instanceof Double) {
            double value = Money.parse(input).doubleValue();
            boolean ceiling = path.equals("market.max-price-percent");
            if (!Double.isFinite(value) || value < 0
                    || (ceiling && value != 0 && value < 100)
                    || (!ceiling && path.endsWith("-percent") && value > 100)
                    || (path.equals("market.price-change-percent-per-stack") && value > 1)
                    || ((path.startsWith("market.baseprice_") || path.equals("market.min-price")) && value == 0)) {
                throw new IllegalArgumentException();
            }
            return value;
        }
        if (path.equals("language")) {
            return switch (input.toLowerCase(Locale.ROOT)) {
                case "de", "deutsch", "german" -> "de";
                case "en", "english", "englisch" -> "en";
                default -> throw new IllegalArgumentException();
            };
        }
        if (path.equals("server-bank.weekly.day")) {
            return DayOfWeek.valueOf(input.toUpperCase(Locale.ROOT)).name();
        }
        if (path.equals("server-bank.weekly.timezone")) {
            return ZoneId.of(input).getId();
        }
        if (path.endsWith(".icon")) {
            Material icon = Material.matchMaterial(input);
            if (icon == null || !icon.isItem() || icon.isAir()) {
                throw new IllegalArgumentException();
            }
            return icon.name();
        }
        return input;
    }

    private void list(CommandSender sender, Map<String, String> options, String[] args) {
        var paths = options.values().stream().distinct().sorted().toList();
        int pages = (paths.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        int page;
        try {
            page = args.length == 1 ? 1 : Integer.parseInt(args[1]);
        } catch (NumberFormatException ex) {
            page = 0;
        }
        if (page < 1 || page > pages) {
            sender.sendMessage(ChatColor.RED + text("settings.page", pages));
            return;
        }
        sender.sendMessage(ChatColor.GOLD + text("settings.list", page, pages));
        int start = (page - 1) * PAGE_SIZE;
        for (String path : paths.subList(start, Math.min(start + PAGE_SIZE, paths.size()))) {
            sender.sendMessage(ChatColor.YELLOW + "/settings " + SHORTCUTS.getOrDefault(path, path)
                + ChatColor.GRAY + " " + plugin.getConfig().get(path));
        }
    }

    List<String> suggest(String[] args) {
        if (args.length == 0 || args.length > 2) {
            return List.of();
        }
        var config = plugin.getConfig();
        var options = options(config);
        List<String> values = new ArrayList<>();
        if (args.length == 1) {
            values.addAll(List.of("list", "taxpercent", "taxminimum", "language", "minpricepercent", "maxpricepercent"));
            values.addAll(options.keySet());
        } else {
            String path = options.get(args[0].toLowerCase(Locale.ROOT));
            if (path == null) {
                return List.of();
            }
            if (config.isBoolean(path)) {
                values.addAll(List.of("true", "false"));
            } else if (path.equals("language")) {
                values.addAll(List.of("de", "en"));
            } else if (path.equals("server-bank.weekly.day")) {
                for (DayOfWeek day : DayOfWeek.values()) {
                    values.add(day.name());
                }
            } else if (path.equals("server-bank.weekly.timezone")) {
                values.addAll(ZoneId.getAvailableZoneIds());
            } else {
                values.add(String.valueOf(config.get(path)));
            }
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return values.stream().distinct().filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix)).limit(80).toList();
    }
}
