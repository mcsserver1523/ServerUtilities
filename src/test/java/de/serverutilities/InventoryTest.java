package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;

class InventoryTest {
    private final Player player = mock(Player.class);
    private final Inventory inventory = mock(Inventory.class);
    private final MarketManager market = mock(MarketManager.class);

    @Test
    void cancelledSellAllNeverTouchesStorage() {
        try (var bukkit = mockStatic(Bukkit.class); var icons = mockStatic(GuiItem.class)) {
            bukkit.when(() -> Bukkit.createInventory(any(SellHolder.class), eq(54), anyString())).thenReturn(inventory);
            when(player.openInventory(inventory)).thenReturn(null);
            MarketGui.openSellAll(player, market);
            verify(player).openInventory(inventory);
            verify(player, never()).getInventory();
        }
    }

    @Test
    void cleanupOnlyMatchesMarkedChartIcons() {
        ItemStack clock = mock(ItemStack.class, RETURNS_DEEP_STUBS);
        when(clock.getType()).thenReturn(Material.CLOCK);
        when(clock.getItemMeta().hasDisplayName()).thenReturn(true);
        when(clock.getItemMeta().getDisplayName()).thenReturn("Zeitraum: Tag");
        assertFalse(GuiListener.isChartGuiItem(clock));
        when(clock.getPersistentDataContainer().has(MarketGui.CHART_ITEM, PersistentDataType.BYTE)).thenReturn(true);
        assertTrue(GuiListener.isChartGuiItem(clock));
    }

    @Test
    void confirmationGroupsStacksAndCloseReturnsDelistedItems() {
        ItemStack stone = mock(ItemStack.class);
        when(stone.getType()).thenReturn(Material.STONE);
        when(stone.getAmount()).thenReturn(64);
        ItemStack delisted = mock(ItemStack.class);
        when(delisted.getType()).thenReturn(Material.DIAMOND);
        when(inventory.getHolder()).thenReturn(new SellHolder());
        when(inventory.getItem(0)).thenReturn(stone);
        when(inventory.getItem(1)).thenReturn(stone);
        when(inventory.getItem(2)).thenReturn(delisted);
        when(market.isSellable(Material.STONE)).thenReturn(true);
        TradeQuote quote = TradeQuote.calculate(TradeType.SELL, 128, 1, 0.01, 0.035, 0.1);
        when(market.sellTaxMinimum()).thenReturn(java.math.BigDecimal.ZERO);
        when(market.quoteBeforeMinimum(Material.STONE, TradeType.SELL, 128)).thenReturn(quote);
        assertEquals(quote.payment(TradeType.SELL).total(), MarketGui.sellTotal(MarketGui.sellQuotes(inventory, market)));

        EconomyManager economy = mock(EconomyManager.class);
        GuiListener listener = new GuiListener(null, economy, market, null);
        listener.settleSellInventory(player, inventory, MarketGui.sellQuotes(inventory, market));
        verify(economy).settleSale(player, Material.STONE, quote.payment(TradeType.SELL), market);
        verify(inventory).clear(0);
        verify(inventory).clear(1);
        verify(inventory, never()).clear(2);

        when(inventory.getItem(0)).thenReturn(null);
        when(inventory.getItem(1)).thenReturn(null);
        PlayerInventory storage = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(storage);
        when(storage.addItem(delisted)).thenReturn(new HashMap<>());
        InventoryCloseEvent close = mock(InventoryCloseEvent.class);
        when(close.getPlayer()).thenReturn(player);
        when(close.getInventory()).thenReturn(inventory);
        listener.onClose(close);
        verify(storage).addItem(delisted);
    }
}
