package de.serverutilities;

import static de.serverutilities.Messages.text;

import java.math.BigDecimal;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

public final class MarketManager {
    private static final int DEFAULT_RARITY_STOCK = 64;

    private final ServerUtilitiesPlugin plugin;
    private final DataStore dataStore;
    private Map<MarketCategory, List<MarketItem>> cachedItemsByCategory;
    private Map<Material, MarketItem> cachedItemsByMaterial;

    public MarketManager(ServerUtilitiesPlugin plugin, DataStore dataStore) {
        this.plugin = plugin;
        this.dataStore = dataStore;
    }

    public void ensureMarketDefaults() {
        FileConfiguration config = plugin.getConfig();
        setDefault(config, "market.baseprice_high", 10000.0);
        setDefault(config, "market.baseprice_low", 0.05);
        setDefault(config, "market.price-change-percent-per-stack", 0.01);
        setDefault(config, "market.min-price", 0.01);
        setDefault(config, "market.min-price-percent", 10.0);
        setDefault(config, "market.max-price-percent", 1000.0);
        setDefault(config, "market.price-history-max-points", 500);
        setDefault(config, "market.stabilization.enabled", true);
        setDefault(config, "market.stabilization.interval-hours", 24);
        setDefault(config, "market.stabilization.factor-percent", 10.0);
        config.set("market.items", null);
        config.set("market.reference-values", null);
        plugin.saveConfig();

        for (MarketCategory category : MarketCategory.ordered()) {
            for (MarketItem item : itemsFor(category)) {
                Material material = item.material();
                getPrice(material);
            }
        }
        dataStore.savePrices();
    }

    static void upgradeMarket(FileConfiguration config, FileConfiguration prices) {
        String version = "market.balance-version";
        // Bukkit also exposes bundled defaults on old servers. Check the saved keys explicitly.
        int installed = config.contains(version, true) ? config.getInt(version) : 1;
        if (installed >= 3) {
            return;
        }
        var defaults = config.getDefaults();
        if (defaults == null) {
            return;
        }
        var previous = new YamlConfiguration();
        if (installed < 2) {
            previous = YamlConfiguration.loadConfiguration(new InputStreamReader(
                MarketManager.class.getResourceAsStream("/market-v1.yml"), StandardCharsets.UTF_8));
        } else if (config.getInt("market.categories.mining.items.minecraft:diamond_block") == 11) {
            // Match nine diamonds to one block even with the reduced sales tax.
            previous.set("diamond", 100);
        }
        double high = config.getDouble("market.baseprice_high");
        double low = config.getDouble("market.baseprice_low");
        double minimum = config.getDouble("market.min-price");
        long now = System.currentTimeMillis();
        for (String category : defaults.getConfigurationSection("market.categories").getKeys(false)) {
            String prefix = "market.categories." + category + ".items.minecraft:";
            for (String id : previous.getKeys(false)) {
                String key = prefix + id;
                int oldStock = previous.getInt(id);
                int newStock = defaults.getInt(key);
                if (newStock <= 0 || !config.contains(key, true) || config.getInt(key) != oldStock) {
                    continue;
                }
                config.set(key, newStock);
                String path = "items." + id.toUpperCase(Locale.ROOT);
                if (prices.contains(path + ".current")) {
                    // Carry the current premium or discount over to the new base without rewriting history.
                    double oldBase = Math.max(low, high / oldStock);
                    double newBase = Math.max(low, high / newStock);
                    if (oldBase <= 0 || oldBase == newBase) {
                        continue;
                    }
                    double price = Math.max(minimum, prices.getDouble(path + ".current") * (newBase / oldBase));
                    prices.set(path + ".current", price);
                    prices.set(path + ".last-stabilized", now);
                    List<String> history = prices.getStringList(path + ".history");
                    history.add(now + ":" + price);
                    prices.set(path + ".history", history);
                }
            }
        }
        if (installed < 2 && config.getDouble("market.price-change-percent-per-stack") == 0.035) {
            config.set("market.price-change-percent-per-stack", 0.01);
        }
        if (installed < 2 && config.getInt("market.stabilization.interval-hours") == 168) {
            config.set("market.stabilization.interval-hours", 24);
        }
        config.set(version, 3);
    }

    private void setDefault(FileConfiguration config, String path, Object value) {
        if (!config.isSet(path)) {
            config.set(path, value);
        }
    }

    public List<MarketItem> itemsFor(MarketCategory category) {
        return new ArrayList<>(itemsByCategory().getOrDefault(category, List.of()));
    }

    public List<MarketItem> allItems() {
        List<MarketItem> items = new ArrayList<>();
        for (MarketCategory category : MarketCategory.ordered()) {
            items.addAll(itemsFor(category));
        }
        return items;
    }

    public String categoryDisplayName(MarketCategory category) {
        String name = plugin.configString("market.categories." + category.configKey() + ".name", category.displayName());
        return category.displayName().equals(name) ? text("category." + category.configKey()) : name;
    }

    public Material categoryIcon(MarketCategory category) {
        Material configured = Material.matchMaterial(plugin.configString("market.categories." + category.configKey() + ".icon", category.icon().name()));
        if (configured == null || !configured.isItem() || configured.isAir()) {
            return category.icon();
        }
        return configured;
    }

    public MarketItem getItem(Material material) {
        MarketItem item = itemsByMaterial().get(material);
        if (item != null) {
            return item;
        }
        return new MarketItem(material, MarketCategory.guess(material), DEFAULT_RARITY_STOCK, false);
    }

    private PriceLimits limits(double base) {
        return PriceLimits.from(base, plugin.configDouble("market.min-price", 0.01),
            plugin.configDouble("market.min-price-percent", 10.0),
            plugin.configDouble("market.max-price-percent", 1000.0));
    }

    public double getPrice(Material material) {
        double base = calculateBasePrice(material);
        return getPrice(material, base, limits(base));
    }

    private double getPrice(Material material, double base, PriceLimits limits) {
        String path = pricePath(material);
        var prices = dataStore.prices();
        if (!prices.contains(path + ".current")) {
            double initial = limits.clamp(base);
            prices.set(path + ".current", initial);
            prices.set(path + ".last-stabilized", System.currentTimeMillis());
            appendPricePoint(material, initial);
            dataStore.savePrices();
            return initial;
        }
        double saved = prices.getDouble(path + ".current");
        double price = limits.clamp(saved);
        if (plugin.configBool("market.stabilization.enabled", true)) {
            long now = System.currentTimeMillis();
            long last = prices.getLong(path + ".last-stabilized", now);
            long interval = Math.max(1L, plugin.configInt("market.stabilization.interval-hours", 24)) * 3_600_000L;
            long periods = (now - last) / interval;
            if (periods > 0 || !prices.contains(path + ".last-stabilized")) {
                double factor = Math.clamp(plugin.configDouble("market.stabilization.factor-percent", 10.0), 0, 100) / 100;
                price = limits.stabilize(price, base, factor, periods);
                prices.set(path + ".last-stabilized", last + periods * interval);
                dataStore.savePrices();
            }
        }
        if (price != saved) {
            prices.set(path + ".current", price);
            appendPricePoint(material, price);
            dataStore.savePrices();
        }
        return price;
    }

    TradeQuote quote(Material material, TradeType type, int amount) {
        TradeQuote quote = quoteBeforeMinimum(material, type, amount);
        return (type == TradeType.SELL ? quote.withMinimum(sellTaxMinimum()) : quote).payment(type);
    }

    TradeQuote quoteBeforeMinimum(Material material, TradeType type, int amount) {
        double base = calculateBasePrice(material);
        PriceLimits limits = limits(base);
        return TradeQuote.calculate(type, amount, getPrice(material, base, limits), limits,
            plugin.configDouble("market.price-change-percent-per-stack", 0.01), sellTaxRate());
    }

    BigDecimal sellTaxMinimum() {
        return BigDecimal.valueOf(Math.max(0, plugin.configDouble("market.sell-tax-minimum", 15.0)));
    }

    public double sellTaxRate() {
        return Math.max(0.0, Math.min(100.0, plugin.configDouble("market.sell-tax-percent", 0.3))) / 100.0;
    }

    public boolean showSellTaxLore() {
        return plugin.configBool("market.gui.show-sell-tax-lore", true);
    }

    void applyTradeMovement(Material material, TradeQuote quote) {
        double next = quote.nextPrice();
        dataStore.prices().set(pricePath(material) + ".current", next);
        dataStore.prices().set(pricePath(material) + ".last-stabilized", System.currentTimeMillis());
        appendPricePoint(material, next);
        dataStore.savePrices();
    }

    public List<PricePoint> getPriceHistory(Material material, TimeRange range) {
        // Stabilization can append a point, so read the current price before taking the snapshot.
        double current = getPrice(material);
        return priceHistory(dataStore.history(DataStore.Log.PRICE, material.name()),
            range, System.currentTimeMillis(), current);
    }

    static List<PricePoint> priceHistory(List<String> raw, TimeRange range, long now, double current) {
        long cutoff = range == TimeRange.ALL ? Long.MIN_VALUE : now - range.millis();
        List<PricePoint> points = new ArrayList<>();
        PricePoint opening = null;
        for (String entry : raw) {
            String[] parts = entry.split(":", 2);
            if (parts.length != 2) {
                continue;
            }
            try {
                long time = Long.parseLong(parts[0]);
                double price = Double.parseDouble(parts[1]);
                if (time < 0 || time > now || !Double.isFinite(price) || price < 0) {
                    continue;
                }
                if (time >= cutoff) {
                    points.add(new PricePoint(time, price));
                } else if (opening == null || time >= opening.time()) {
                    opening = new PricePoint(time, price);
                }
            } catch (NumberFormatException ignored) {
                // A malformed saved entry should not prevent viewing the remaining history.
            }
        }
        points.sort(java.util.Comparator.comparingLong(PricePoint::time));
        if (opening != null) {
            points.addFirst(new PricePoint(cutoff, opening.price()));
        }
        if (points.isEmpty() || points.getLast().price() != current) {
            points.add(new PricePoint(now, current));
        }
        return points;
    }

    public double calculateBasePrice(Material material) {
        int rarity = Math.max(1, getItem(material).rarityStock());
        double high = plugin.getConfig().getDouble("market.baseprice_high", 10000.0);
        double low = plugin.getConfig().getDouble("market.baseprice_low", 0.05);
        double price = high / rarity;
        return Math.max(low, price);
    }

    public void setItemEnabled(Material material, boolean enabled) {
        if (enabled) {
            setItemCategory(material, MarketCategory.guess(material));
            return;
        }
        FileConfiguration config = liveConfig();
        for (MarketCategory category : MarketCategory.ordered()) {
            config.set(categoryItemsPath(category) + "." + itemKey(material), null);
        }
        saveLiveConfig(config);
    }

    public void setItemCategory(Material material, MarketCategory category) {
        int rarity = Math.max(1, getItem(material).rarityStock());
        FileConfiguration config = liveConfig();
        for (MarketCategory existingCategory : MarketCategory.ordered()) {
            config.set(categoryItemsPath(existingCategory) + "." + itemKey(material), null);
        }
        config.set(categoryItemsPath(category) + "." + itemKey(material), rarity);
        saveLiveConfig(config);
    }

    public boolean isSellable(Material material) {
        return material != null && material.isItem() && !material.isAir() && getItem(material).enabled();
    }

    public void resetPrice(Material material) {
        resetPriceData(material);
        dataStore.savePrices();
    }

    public int resetAllPrices() {
        int count = 0;
        for (MarketCategory category : MarketCategory.ordered()) {
            for (MarketItem item : itemsFor(category)) {
                resetPriceData(item.material());
                count++;
            }
        }
        dataStore.savePrices();
        return count;
    }

    private void resetPriceData(Material material) {
        double base = calculateBasePrice(material);
        double price = limits(base).clamp(base);
        dataStore.prices().set(pricePath(material) + ".current", price);
        dataStore.prices().set(pricePath(material) + ".last-stabilized", System.currentTimeMillis());
        dataStore.clear(DataStore.Log.PRICE, material.name());
        appendPricePoint(material, price);
    }

    private Map<MarketCategory, List<MarketItem>> itemsByCategory() {
        if (cachedItemsByCategory == null || cachedItemsByMaterial == null) {
            reloadMarketCache();
        }
        return cachedItemsByCategory;
    }

    private Map<Material, MarketItem> itemsByMaterial() {
        if (cachedItemsByCategory == null || cachedItemsByMaterial == null) {
            reloadMarketCache();
        }
        return cachedItemsByMaterial;
    }

    void reloadMarketCache() {
        FileConfiguration config = liveConfig();
        Map<MarketCategory, List<MarketItem>> byCategory = new EnumMap<>(MarketCategory.class);
        Map<Material, MarketItem> byMaterial = new EnumMap<>(Material.class);
        for (MarketCategory category : MarketCategory.ordered()) {
            List<MarketItem> items = configuredItemsFor(config, category);
            byCategory.put(category, List.copyOf(items));
            for (MarketItem item : items) {
                byMaterial.put(item.material(), item);
            }
        }
        cachedItemsByCategory = byCategory;
        cachedItemsByMaterial = byMaterial;
    }

    private List<MarketItem> configuredItemsFor(FileConfiguration config, MarketCategory category) {
        List<MarketItem> items = new ArrayList<>();
        ConfigurationSection section = config.getConfigurationSection(categoryItemsPath(category));
        if (section == null) {
            return items;
        }
        for (String key : section.getKeys(false)) {
            Material material = Material.matchMaterial(key);
            if (material == null || !material.isItem() || material.isAir()) {
                plugin.getLogger().warning(text("error.item", category.configKey(), key));
                continue;
            }
            int rarity = Math.max(1, section.getInt(key, DEFAULT_RARITY_STOCK));
            items.add(new MarketItem(material, category, rarity, true));
        }
        return items;
    }

    private FileConfiguration liveConfig() {
        // Read the saved server config without bundled defaults, otherwise removed market items reappear.
        return YamlConfiguration.loadConfiguration(configFile());
    }

    private void saveLiveConfig(FileConfiguration config) {
        try {
            config.save(configFile());
            plugin.reloadConfig();
            reloadMarketCache();
        } catch (IOException exception) {
            plugin.getLogger().severe(text("error.market", exception.getMessage()));
        }
    }

    private File configFile() {
        return new File(plugin.getDataFolder(), "config.yml");
    }

    private void appendPricePoint(Material material, double price) {
        dataStore.append(DataStore.Log.PRICE, material.name(), System.currentTimeMillis(), Double.toString(price),
            plugin.configInt("market.price-history-max-points", 500));
    }

    private String categoryItemsPath(MarketCategory category) {
        return "market.categories." + category.configKey() + ".items";
    }

    private String itemKey(Material material) {
        return material.getKey().toString().toLowerCase(Locale.ROOT);
    }

    private String pricePath(Material material) {
        return "items." + material.name();
    }
}
