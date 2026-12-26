package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import org.junit.jupiter.api.Test;

class TradeQuoteTest {
    private TradeQuote quote(TradeType type, int amount, double price) {
        return TradeQuote.calculate(type, amount, price, 0.01, 0.035, 0.10);
    }

    @Test
    void subCentTaxIsWaivedEvenWithAMinimum() {
        for (double price : new double[]{0.01, 0.64, 3.33}) {
            var sale = TradeQuote.calculate(TradeType.SELL, 1, price, 0.01, 0, 0.003);
            for (int minimum : new int[]{0, 15}) {
                var paid = sale.withMinimum(BigDecimal.valueOf(minimum)).payment(TradeType.SELL);
                assertEquals(0, paid.tax().signum());
                assertEquals(BigDecimal.valueOf(price), paid.total());
            }
        }
    }

    @Test
    void exactlyOneCentIsTaxableButMinimumMustLeaveAPayout() {
        var sale = TradeQuote.calculate(TradeType.SELL, 1, 1, 0.01, 0, 0.01);
        assertEquals(new BigDecimal("0.99"), sale.withMinimum(BigDecimal.TEN).payment(TradeType.SELL).total());
        var threshold = TradeQuote.calculate(TradeType.SELL, 1, 15.01, 0.01, 0, 0.003);
        assertEquals(new BigDecimal("0.01"), threshold.withMinimum(BigDecimal.valueOf(15)).payment(TradeType.SELL).total());
    }

    @Test
    void basketChecksTaxThresholdBeforeAllocatingOrTruncating() {
        for (int count : new int[]{2, 4}) {
            var basket = new LinkedHashMap<Integer, TradeQuote>();
            for (int i = 0; i < count; i++) {
                basket.put(i, TradeQuote.calculate(TradeType.SELL, 1, 1, 0.01, 0, 0.003));
            }
            TradeQuote.applyBasketMinimum(basket, BigDecimal.ZERO);
            TradeQuote.roundBasketPayouts(basket);
            assertEquals(new BigDecimal(count == 2 ? "2.00" : "3.98"),
                basket.values().stream().map(TradeQuote::total).reduce(BigDecimal.ZERO, BigDecimal::add));
            assertEquals(0, new BigDecimal(count == 2 ? "0" : "0.012").compareTo(
                basket.values().stream().map(TradeQuote::tax).reduce(BigDecimal.ZERO, BigDecimal::add)));
        }
    }

    @Test
    void roundTripReturnsOnlyTheUntaxedPortion() {
        for (int count : new int[]{1, 64, 256, 2304}) {
            TradeQuote buy = quote(TradeType.BUY, count, 0.125);
            TradeQuote sell = quote(TradeType.SELL, count, buy.nextPrice());
            assertEquals(0.125, sell.nextPrice(), 1e-12);
            assertEquals(0, buy.total().compareTo(sell.total().add(sell.tax())));
            assertTrue(sell.total().compareTo(buy.total()) < 0);
        }
    }

    @Test
    void splittingStacksPreservesTotalsTaxesAndPriceFloor() {
        TradeQuote full = quote(TradeType.SELL, 128, 0.0105);
        TradeQuote first = quote(TradeType.SELL, 64, 0.0105);
        TradeQuote second = quote(TradeType.SELL, 64, first.nextPrice());
        assertEquals(first.total().add(second.total()), full.total());
        assertEquals(first.tax().add(second.tax()), full.tax());
        assertEquals(0.01, full.nextPrice());
        assertEquals(second.nextPrice(), full.nextPrice());
    }
}
