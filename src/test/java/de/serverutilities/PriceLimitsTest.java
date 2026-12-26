package de.serverutilities;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class PriceLimitsTest {
    @Test
    void percentageLimitsAreIndependentAndRespectAbsoluteFloor() {
        assertEquals(new PriceLimits(10, 1000), PriceLimits.from(100, 0.01, 10, 1000));
        assertEquals(new PriceLimits(0.01, 1000), PriceLimits.from(100, 0.01, 0, 1000));
        assertEquals(new PriceLimits(10, Double.POSITIVE_INFINITY), PriceLimits.from(100, 0.01, 10, 0));
        assertEquals(new PriceLimits(0.01, Double.POSITIVE_INFINITY), PriceLimits.from(0.05, 0.01, 0, 0));
        assertEquals(0.01, PriceLimits.from(0.05, 0.01, 10, 1000).minimum());
    }

    @Test
    void centStepsApplyInBothDirectionsAndRespectLimits() {
        PriceLimits limits = PriceLimits.from(0.05, 0.01, 10, 1000);
        assertEquals(0.02, PriceLimits.step(0.01, 0.011));
        assertEquals(0.02, TradeQuote.calculate(TradeType.BUY, 1, 0.01, limits, 0.1, 0).nextPrice());
        assertEquals(0.01, TradeQuote.calculate(TradeType.SELL, 1, 0.02, limits, 0.1, 0).nextPrice());
        assertEquals(0.01, TradeQuote.calculate(TradeType.BUY, 1, 0.01, limits, 0, 0).nextPrice());
        var buy = TradeQuote.calculate(TradeType.BUY, 128, 0.01, limits, 0.01, 0);
        var sell = TradeQuote.calculate(TradeType.SELL, 128, buy.nextPrice(), limits, 0.01, 0);
        assertEquals(0.50, buy.nextPrice());
        assertEquals(0.01, sell.nextPrice());
        assertTrue(sell.total().compareTo(buy.total()) <= 0);
        var first = TradeQuote.calculate(TradeType.BUY, 13, 0.01, limits, 0.01, 0);
        var rest = TradeQuote.calculate(TradeType.BUY, 115, first.nextPrice(), limits, 0.01, 0);
        assertEquals(buy.total(), first.total().add(rest.total()));
    }

    @Test
    void stabilizationStopsAtBaseAndSkipsDisabledMovement() {
        var limits = PriceLimits.from(0.02, 0.01, 10, 1000);
        assertEquals(0.02, limits.stabilize(0.01, 0.02, 0.1, 1));
        assertEquals(0.02, limits.stabilize(0.025, 0.02, 0.1, 1));
        assertEquals(0.02, limits.stabilize(0.08, 0.02, 0.1, 10));
        assertEquals(0.08, limits.stabilize(0.08, 0.02, 0, 10));
        assertEquals(0.06, limits.stabilize(0.08, 0.02, 0.1, 2), 1e-12);
    }
}
