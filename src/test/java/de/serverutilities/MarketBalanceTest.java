package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class MarketBalanceTest {
    private final YamlConfiguration defaults = YamlConfiguration.loadConfiguration(
        new InputStreamReader(getClass().getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));
    private final Map<String, Double> base = new HashMap<>();

    MarketBalanceTest() {
        var categories = defaults.getConfigurationSection("market.categories");
        for (String category : categories.getKeys(false)) {
            var items = categories.getConfigurationSection(category + ".items");
            for (String key : items.getKeys(false)) {
                int stock = items.getInt(key);
                assertTrue(stock > 0, key);
                base.put(key.substring("minecraft:".length()), Math.max(defaults.getDouble("market.baseprice_low"),
                    defaults.getDouble("market.baseprice_high") / stock));
            }
        }
    }

    private double trade(TradeType type, String item, int amount) {
        return TradeQuote.calculate(type, amount, base.get(item), defaults.getDouble("market.min-price"),
            defaults.getDouble("market.price-change-percent-per-stack"),
            defaults.getDouble("market.sell-tax-percent") / 100).total().doubleValue();
    }

    private void check(String output, int quantity, double cost) {
        assertTrue(trade(TradeType.SELL, output, quantity) <= cost, output);
    }

    @Test
    void buyingInputsAndSellingCraftsDoesNotCreateMoneyAtBasePrices() {
        for (String wood : List.of("oak", "spruce", "birch", "jungle", "acacia", "dark_oak",
                "mangrove", "cherry", "pale_oak", "crimson", "warped")) {
            String planks = wood + "_planks";
            check(planks, 4, base.get(wood + (List.of("warped", "crimson").contains(wood) ? "_stem" : "_log")));
            check("stick", 4, 2 * base.get(planks));
            check("chest", 1, 8 * base.get(planks));
            check("bowl", 4, 3 * base.get(planks));
        }
        double iron = base.get("iron_ingot");
        check("hopper", 1, 5 * iron + base.get("chest"));
        check("anvil", 1, 31 * iron);
        check("lodestone", 1, iron + 8 * base.get("stone"));
        check("name_tag", 1, base.get("sugar_cane") + base.get("copper_ingot") / 9);
        check("saddle", 1, iron + 3 * base.get("leather"));
        check("bread", 1, 3 * base.get("wheat"));
        check("bow", 1, 3 * (base.get("stick") + base.get("string")));
        check("fishing_rod", 1, 3 * base.get("stick") + 2 * base.get("string"));
        check("glass", 1, base.get("sand"));
        check("sandstone", 1, 4 * base.get("sand"));
        for (String id : base.keySet()) {
            if (id.endsWith("_glazed_terracotta")) {
                check(id, 1, base.get(id.replace("_glazed", "")));
            }
        }
    }

    @Test
    void compressionAndUnpackingAreBalancedInBothDirections() {
        for (String item : List.of("iron_ingot", "copper_ingot", "gold_ingot", "coal", "lapis_lazuli",
                "diamond", "emerald", "redstone", "raw_copper", "raw_iron", "raw_gold", "wheat")) {
            String block = item.equals("wheat") ? "hay_block" : item.replace("_ingot", "").replace("_lazuli", "") + "_block";
            check(block, 1, 9 * base.get(item));
            check(item, 9, base.get(block));
        }
    }

    @Test
    void upgradesOldDefaultsOnlyOnceAndRetainsPriceHistory() {
        var config = new YamlConfiguration();
        config.setDefaults(defaults);
        String mining = "market.categories.mining.items.minecraft:";
        config.set(mining + "diamond", 80);
        config.set(mining + "iron_ingot", 1234);
        config.set("market.price-change-percent-per-stack", 0.035);
        config.set("market.stabilization.interval-hours", 12);
        var prices = new YamlConfiguration();
        prices.set("items.DIAMOND.current", 150.0);
        prices.set("items.DIAMOND.history", List.of("1:150.0"));
        prices.set("items.IRON_INGOT.current", 7.0);
        MarketManager.upgradeMarket(config, prices);
        assertEquals(99, config.getInt(mining + "diamond"));
        assertEquals(12000.0 / 99, prices.getDouble("items.DIAMOND.current"), 0.00001);
        assertEquals(1234, config.getInt(mining + "iron_ingot"));
        assertEquals(7, prices.getDouble("items.IRON_INGOT.current"));
        assertFalse(config.contains(mining + "gold_ingot", true));
        assertEquals(0.01, config.getDouble("market.price-change-percent-per-stack"));
        assertEquals(12, config.getInt("market.stabilization.interval-hours"));
        config.set(mining + "diamond", 80);
        MarketManager.upgradeMarket(config, prices);
        assertEquals(80, config.getInt(mining + "diamond"));
        var history = prices.getStringList("items.DIAMOND.history");
        assertEquals(2, history.size());
        assertEquals("1:150.0", history.getFirst());
    }
}
