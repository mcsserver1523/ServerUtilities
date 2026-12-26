package de.serverutilities;

import static de.serverutilities.Messages.text;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;

public final class MarketGui {
    private static final int[] MAIN_CATEGORY_SLOTS = {10, 11, 12, 13, 14, 15, 16};
    private static final int[] CATEGORY_ITEM_SLOTS = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
    private static final int CATEGORY_BACK_SLOT = 0;
    private static final int CATEGORY_NEXT_SLOT = 8;
    private static final int TRADE_BACK_SLOT = 0;
    private static final int SELL_CONFIRM_SLOT = 49;
    private static final int[] BUY_SLOTS = {12, 11, 10, 9};
    private static final int[] SELL_SLOTS = {14, 15, 16, 17};
    private static final int[] AMOUNTS = {1, 8, 32, 64};
    static final NamespacedKey CHART_ITEM = new NamespacedKey("serverutilities", "chart_item");
    private static final Map<UUID, ChartWindow> CHART_SESSIONS = new HashMap<>();

    private MarketGui() {
    }

    public static void openMain(Player player, MarketManager marketManager, boolean admin) {
        Inventory inventory = Bukkit.createInventory(new MainMarketHolder(admin), 27, admin ? text("market.edit") : text("market.title"));
        fill(inventory);
        List<MarketCategory> categories = MarketCategory.ordered();
        for (int index = 0; index < categories.size(); index++) {
            MarketCategory category = categories.get(index);
            inventory.setItem(MAIN_CATEGORY_SLOTS[index], GuiItem.item(marketManager.categoryIcon(category), marketManager.categoryDisplayName(category), text("market.browse")));
        }
        player.openInventory(inventory);
    }

    public static void openCategory(Player player, MarketManager marketManager, MarketCategory category, int page, boolean admin) {
        Inventory inventory = Bukkit.createInventory(new CategoryHolder(category, page, admin), 36, marketManager.categoryDisplayName(category));
        fillExcept(inventory, CATEGORY_ITEM_SLOTS);
        inventory.setItem(4, GuiItem.item(marketManager.categoryIcon(category), marketManager.categoryDisplayName(category), text("market.category")));
        inventory.setItem(CATEGORY_BACK_SLOT, GuiItem.item(Material.ARROW, page == 0 ? text("market.back") : text("market.previous")));

        List<MarketItem> items = marketManager.itemsFor(category);
        int maxPage = Math.max(0, (items.size() - 1) / CATEGORY_ITEM_SLOTS.length);
        if (page < maxPage) {
            inventory.setItem(CATEGORY_NEXT_SLOT, GuiItem.item(Material.ARROW, text("market.next")));
        }

        int offset = page * CATEGORY_ITEM_SLOTS.length;
        for (int slotIndex = 0; slotIndex < CATEGORY_ITEM_SLOTS.length; slotIndex++) {
            int itemIndex = offset + slotIndex;
            if (itemIndex >= items.size()) {
                break;
            }
            Material material = items.get(itemIndex).material();
            double price = marketManager.getPrice(material);
            inventory.setItem(CATEGORY_ITEM_SLOTS[slotIndex], GuiItem.item(material, readable(material), text("market.price", Money.format(price)), admin ? text("market.admin") : text("market.trade")));
        }
        player.openInventory(inventory);
    }

    public static void openTrade(Player player, MarketManager marketManager, Material material, MarketCategory category, int page, boolean admin) {
        Inventory inventory = Bukkit.createInventory(new TradeHolder(material, category, page, admin), 27, readable(material));
        fillExcept(inventory, TRADE_BACK_SLOT, 4, 9, 10, 11, 12, 13, 14, 15, 16, 17);
        inventory.setItem(TRADE_BACK_SLOT, GuiItem.item(Material.ARROW, text("market.return")));
        inventory.setItem(4, GuiItem.item(Material.MAP, text("market.chart"), text("market.chartHint")));
        double unitPrice = marketManager.getPrice(material);
        inventory.setItem(13, GuiItem.item(material, readable(material), text("market.price", Money.format(unitPrice))));

        for (int index = 0; index < AMOUNTS.length; index++) {
            int amount = AMOUNTS[index];
            BigDecimal total = marketManager.quote(material, TradeType.BUY, amount).total();
            TradeQuote sale = marketManager.quote(material, TradeType.SELL, amount);
            inventory.setItem(BUY_SLOTS[index], GuiItem.item(Material.GREEN_CANDLE, amount, text("market.buy", amount), List.of(text("market.cost", Money.format(total)))));
            List<String> sellLore = saleLore(sale.total(), sale.tax(), marketManager);
            inventory.setItem(SELL_SLOTS[index], GuiItem.item(Material.RED_CANDLE, amount, text("market.sell", amount), sellLore));
        }
        player.openInventory(inventory);
    }

    public static void openChart(Player player, MarketManager marketManager, Material material, TimeRange range) {
        MarketItem item = marketManager.getItem(material);
        openChart(player, marketManager, material, range, item.category(), pageForItem(marketManager, item.category(), material), false);
    }

    public static void openChart(Player player, MarketManager marketManager, Material material, TimeRange range, MarketCategory category, int page, boolean admin) {
        List<PricePoint> history = marketManager.getPriceHistory(material, range);
        showChart(player, new ChartSession(material, null, range, category, page, admin),
            readable(material), history, List.of());
    }

    public static void openPlayerHistory(Player viewer, EconomyManager economyManager, OfflinePlayer target, TimeRange range) {
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        List<String> details = new ArrayList<>();
        details.add(text("board.deaths") + ": " + economyManager.getDeaths(target.getUniqueId()));
        List<String> entries = economyManager.getHistory(target);
        details.add(entries.isEmpty() ? text("history.empty") : text("chart.trades"));
        entries.stream().limit(8).forEach(details::add);
        showChart(viewer, new ChartSession(null, target.getUniqueId(), range, null, 0, false),
            name, economyManager.getBalanceHistory(target, range), details);
    }

    private static void showChart(Player player, ChartSession session, String name,
                                  List<PricePoint> history, List<String> details) {
        ChartWindow window = CHART_SESSIONS.get(player.getUniqueId());
        if (window == null || !window.inventory().equals(player.getOpenInventory().getTopInventory())) {
            InventoryView view = MenuType.CARTOGRAPHY_TABLE.builder().checkReachable(false)
                .title(Component.text(session.balance() ? text("chart.balance") : text("market.chart"))).build(player);
            player.openInventory(view);
            if (!view.getTopInventory().equals(player.getOpenInventory().getTopInventory())) {
                return;
            }
            MapView mapView = Bukkit.createMap(player.getWorld());
            mapView.setScale(MapView.Scale.CLOSEST);
            window = new ChartWindow(view.getTopInventory(), mapView, session);
        } else {
            window = new ChartWindow(window.inventory(), window.map(), session);
        }
        CHART_SESSIONS.put(player.getUniqueId(), window);
        MapView mapView = window.map();
        for (MapRenderer renderer : new ArrayList<>(mapView.getRenderers())) {
            mapView.removeRenderer(renderer);
        }
        mapView.addRenderer(new PriceMapRenderer(history));

        double current = history.getLast().price();
        double change = current - history.getFirst().price();
        var stats = history.stream().mapToDouble(PricePoint::price).summaryStatistics();
        List<String> lore = new ArrayList<>();
        lore.add(text("chart.period", session.range().label()));
        // Common materials often move by less than a cent.
        java.text.DecimalFormat format = Money.formatter(session.balance() ? "#,##0.00" : "#,##0.00######");
        lore.add(text("chart.start", format.format(history.getFirst().price())));
        lore.add(text("chart.current", format.format(current)));
        lore.add(text("chart.high", format.format(stats.getMax())));
        lore.add(text("chart.low", format.format(stats.getMin())));
        lore.add(session.balance() ? text("chart.booking") : text("chart.change"));
        lore.addAll(details);
        String trend = change == 0 ? ChatColor.WHITE + text("chart.flat")
            : change > 0 ? ChatColor.GREEN + text("chart.up") : ChatColor.RED + text("chart.down");
        ItemStack map = GuiItem.mapItem(mapView, name + " – " + trend, lore.toArray(String[]::new));
        ItemStack clock = GuiItem.item(Material.CLOCK, text("chart.period", session.range().label()),
            text("chart.next", session.range().next().label()));
        for (ItemStack icon : List.of(map, clock)) {
            icon.editMeta(meta -> meta.getPersistentDataContainer().set(CHART_ITEM, PersistentDataType.BYTE, (byte) 1));
        }
        // The cartography menu recalculates its output. Keep both controls in the input slots.
        window.inventory().setItem(0, map);
        window.inventory().setItem(1, clock);
        player.updateInventory();
        player.sendMap(mapView);
        Bukkit.getScheduler().runTask(org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(MarketGui.class), () -> {
            if (player.isOnline() && chartSession(player, player.getOpenInventory().getTopInventory()) == session) {
                player.sendMap(mapView);
            }
        });
    }

    static final int LANGUAGE_SLOT = 22;

    public static void openSettings(Player player, ServerUtilitiesPlugin plugin) {
        List<String> keys = settingKeys();
        Inventory inventory = Bukkit.createInventory(new SettingsHolder(), 27, text("settings.title"));
        fill(inventory);
        for (int index = 0; index < keys.size(); index++) {
            String key = keys.get(index);
            boolean enabled = plugin.isFeatureEnabled(key);
            inventory.setItem(index, GuiItem.item(enabled ? Material.LIME_DYE : Material.GRAY_DYE,
                text("settings." + key), text(enabled ? "settings.enabled" : "settings.disabled"),
                text(enabled ? "settings.disable" : "settings.enable")));
        }
        boolean german = Messages.language().equals("de");
        inventory.setItem(LANGUAGE_SLOT, GuiItem.item(Material.WRITABLE_BOOK, text("settings.language"),
            text("settings.current", german ? "Deutsch" : "English"),
            text("settings.switch", german ? "English" : "Deutsch")));
        player.openInventory(inventory);
    }

    public static List<String> settingKeys() {
        return List.of(
            "scoreboard",
            "market",
            "deaths",
            "history",
            "donations",
            "server-bank",
            "market-graphs",
            "balance-graphs",
            "sell-gui",
            "sellall",
            "direct-market-commands",
            "market-search"
        );
    }

    public static void openSell(Player player, MarketManager marketManager) {
        Inventory inventory = Bukkit.createInventory(new SellHolder(), 54, text("market.sellTitle"));
        fillSellBar(inventory, List.of(text("market.net", Money.format(BigDecimal.ZERO))));
        player.openInventory(inventory);
    }

    public static void openSellAll(Player player, MarketManager marketManager) {
        Inventory inventory = Bukkit.createInventory(new SellHolder(), 54, text("market.sellTitle"));
        fillSellBar(inventory, List.of(text("market.net", Money.format(BigDecimal.ZERO))));
        InventoryView opened = player.openInventory(inventory);
        if (opened == null || !inventory.equals(player.getOpenInventory().getTopInventory())) {
            return;
        }
        // Only transfer items once the sale window is open and owns the close event.
        var storage = player.getInventory();
        int size = storage.getStorageContents().length;
        for (int slot = 0; slot < size; slot++) {
            ItemStack stack = storage.getItem(slot);
            if (stack == null || !marketManager.isSellable(stack.getType())) {
                continue;
            }
            var leftovers = inventory.addItem(stack.clone());
            storage.setItem(slot, leftovers.get(0));
        }
        updateSellConfirm(inventory, marketManager);
    }

    public static boolean isSellStorageSlot(int slot) {
        return slot >= 0 && slot < 45;
    }

    public static boolean isSellConfirmSlot(int slot) {
        return slot == SELL_CONFIRM_SLOT;
    }

    static Map<Material, TradeQuote> sellQuotes(Inventory inventory, MarketManager marketManager) {
        Map<Material, Integer> counts = new EnumMap<>(Material.class);
        for (int slot = 0; slot < 45; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack != null && marketManager.isSellable(stack.getType())) {
                counts.merge(stack.getType(), stack.getAmount(), Integer::sum);
            }
        }
        Map<Material, TradeQuote> quotes = new EnumMap<>(Material.class);
        counts.forEach((material, amount) -> quotes.put(material, marketManager.quoteBeforeMinimum(material, TradeType.SELL, amount)));
        TradeQuote.applyBasketMinimum(quotes, marketManager.sellTaxMinimum());
        TradeQuote.roundBasketPayouts(quotes);
        return quotes;
    }

    static BigDecimal sellTotal(Map<Material, TradeQuote> quotes) {
        return quotes.values().stream().map(TradeQuote::total).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public static void updateSellConfirm(Inventory inventory, MarketManager marketManager) {
        var quotes = sellQuotes(inventory, marketManager);
        BigDecimal tax = quotes.values().stream().map(TradeQuote::tax).reduce(BigDecimal.ZERO, BigDecimal::add);
        fillSellBar(inventory, saleLore(sellTotal(quotes), tax, marketManager));
    }

    private static List<String> saleLore(BigDecimal net, BigDecimal tax, MarketManager market) {
        List<String> lore = new ArrayList<>();
        lore.add(text("market.net", Money.format(net)));
        if (market.showSellTaxLore()) {
            String percent = Money.format(market.sellTaxRate() * 100);
            BigDecimal minimum = market.sellTaxMinimum();
            lore.add(minimum.signum() == 0 || tax.compareTo(minimum) < 0 ? text("market.percentOnly", percent)
                : text("market.tax", percent, Money.format(minimum)));
            if (net.signum() > 0) {
                lore.add(text("market.taxAmount", Money.format(tax)));
            }
        }
        if (net.signum() == 0 && tax.signum() > 0) {
            lore.add(text("sell.tooSmall"));
        }
        return lore;
    }

    static ChartSession chartSession(Player player, Inventory inventory) {
        ChartWindow window = CHART_SESSIONS.get(player.getUniqueId());
        return window != null && window.inventory().equals(inventory) ? window.session() : null;
    }

    static void clearChartSession(Player player) {
        CHART_SESSIONS.remove(player.getUniqueId());
    }

    public static int amountFromTradeSlot(int slot) {
        for (int index = 0; index < AMOUNTS.length; index++) {
            if (BUY_SLOTS[index] == slot || SELL_SLOTS[index] == slot) {
                return AMOUNTS[index];
            }
        }
        return 0;
    }

    public static TradeType tradeTypeFromSlot(int slot) {
        for (int buySlot : BUY_SLOTS) {
            if (buySlot == slot) {
                return TradeType.BUY;
            }
        }
        for (int sellSlot : SELL_SLOTS) {
            if (sellSlot == slot) {
                return TradeType.SELL;
            }
        }
        return null;
    }

    public static int categoryBackSlot() {
        return CATEGORY_BACK_SLOT;
    }

    public static int categoryNextSlot() {
        return CATEGORY_NEXT_SLOT;
    }

    public static int tradeBackSlot() {
        return TRADE_BACK_SLOT;
    }

    public static boolean hasNextCategoryPage(MarketManager marketManager, MarketCategory category, int page) {
        List<MarketItem> items = marketManager.itemsFor(category);
        int maxPage = Math.max(0, (items.size() - 1) / CATEGORY_ITEM_SLOTS.length);
        return page < maxPage;
    }

    public static MarketCategory categoryFromMainSlot(int slot) {
        List<MarketCategory> categories = MarketCategory.ordered();
        for (int index = 0; index < MAIN_CATEGORY_SLOTS.length; index++) {
            if (MAIN_CATEGORY_SLOTS[index] == slot && index < categories.size()) {
                return categories.get(index);
            }
        }
        return null;
    }

    public static int itemIndexFromCategorySlot(int slot) {
        for (int index = 0; index < CATEGORY_ITEM_SLOTS.length; index++) {
            if (CATEGORY_ITEM_SLOTS[index] == slot) {
                return index;
            }
        }
        return -1;
    }

    public static int pageForItem(MarketManager marketManager, MarketCategory category, Material material) {
        List<MarketItem> items = marketManager.itemsFor(category);
        for (int index = 0; index < items.size(); index++) {
            if (items.get(index).material() == material) {
                return index / CATEGORY_ITEM_SLOTS.length;
            }
        }
        return 0;
    }

    public static String readable(Material material) {
        return Messages.itemName(material.name());
    }

    private static void fill(Inventory inventory) {
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            inventory.setItem(slot, GuiItem.filler());
        }
    }

    private static void fillExcept(Inventory inventory, int... openSlots) {
        fill(inventory);
        for (int slot : openSlots) {
            inventory.clear(slot);
        }
    }

    private static void fillSellBar(Inventory inventory, List<String> lore) {
        for (int slot = 45; slot < inventory.getSize(); slot++) {
            inventory.setItem(slot, GuiItem.filler());
        }
        inventory.setItem(SELL_CONFIRM_SLOT, GuiItem.item(Material.GREEN_STAINED_GLASS_PANE, text("market.confirm"), lore.toArray(String[]::new)));
    }

    private record ChartWindow(Inventory inventory, MapView map, ChartSession session) {}

    record ChartSession(Material material, UUID target, TimeRange range, MarketCategory category, int page, boolean admin) {
        boolean balance() {
            return target != null;
        }
    }
}
