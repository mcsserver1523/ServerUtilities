package de.serverutilities;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

record TradeQuote(int amount, BigDecimal total, BigDecimal tax, double nextPrice) {
    private static final BigDecimal CENT = new BigDecimal("0.01");

    static TradeQuote calculate(TradeType type, int amount, double price, double floor,
                                double changePerStack, double taxRate) {
        return calculate(type, amount, price, new PriceLimits(floor, Double.POSITIVE_INFINITY), changePerStack, taxRate);
    }

    static TradeQuote calculate(TradeType type, int amount, double price, PriceLimits limits,
                                double changePerStack, double taxRate) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Trade amount must be positive");
        }
        price = limits.clamp(price);
        double step = Math.pow(1.0 + Math.max(0, changePerStack), 1.0 / 64);
        BigDecimal gross = BigDecimal.ZERO;
        // A sale retraces the buy curve, charging the same price for each unit in reverse.
        for (int i = 0; i < amount; i++) {
            if (type == TradeType.SELL) {
                price = limits.clamp(PriceLimits.step(price, price / step));
            }
            gross = gross.add(BigDecimal.valueOf(price).setScale(8, RoundingMode.HALF_UP));
            if (type == TradeType.BUY) {
                price = limits.clamp(PriceLimits.step(price, price * step));
            }
        }
        BigDecimal tax = type == TradeType.SELL ? gross.multiply(BigDecimal.valueOf(taxRate)) : BigDecimal.ZERO;
        return new TradeQuote(amount, gross.subtract(tax), tax, price);
    }

    BigDecimal gross() {
        return total.add(tax);
    }

    TradeQuote withMinimum(BigDecimal minimum) {
        BigDecimal due = checkoutTax(gross(), tax, minimum);
        return due.compareTo(tax) == 0 ? this : withTax(due);
    }

    private static BigDecimal checkoutTax(BigDecimal gross, BigDecimal percentageTax, BigDecimal minimum) {
        // Test the unrounded percentage for the whole sale before applying a minimum.
        if (percentageTax.compareTo(CENT) < 0) {
            return BigDecimal.ZERO;
        }
        if (gross.subtract(minimum).compareTo(CENT) < 0) {
            return percentageTax;
        }
        return percentageTax.max(minimum);
    }

    TradeQuote payment(TradeType type) {
        // Subtracting a fractional cost and flooring the balance charges the next whole cent.
        BigDecimal cash = type == TradeType.BUY ? total.setScale(2, RoundingMode.UP) : Money.cents(total);
        return new TradeQuote(amount, cash, tax, nextPrice);
    }

    static void roundBasketPayouts(Map<?, TradeQuote> quotes) {
        // Carry fractions across materials to truncate only once for the entire checkout.
        BigDecimal carry = BigDecimal.ZERO;
        for (var entry : quotes.entrySet()) {
            TradeQuote quote = entry.getValue();
            BigDecimal unrounded = quote.total.add(carry);
            BigDecimal cash = Money.cents(unrounded);
            carry = unrounded.subtract(cash);
            entry.setValue(new TradeQuote(quote.amount, cash, quote.tax, quote.nextPrice));
        }
    }

    private TradeQuote withTax(BigDecimal value) {
        return new TradeQuote(amount, gross().subtract(value), value, nextPrice);
    }

    // One minimum per checkout. Allocate it across materials so history and bank credits reconcile.
    static void applyBasketMinimum(Map<?, TradeQuote> quotes, BigDecimal minimum) {
        BigDecimal gross = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        for (TradeQuote quote : quotes.values()) {
            gross = gross.add(quote.gross());
            tax = tax.add(quote.tax());
        }
        BigDecimal remaining = checkoutTax(gross, tax, minimum);
        if (remaining.compareTo(tax) == 0) {
            return;
        }
        for (var entry : quotes.entrySet()) {
            TradeQuote quote = entry.getValue();
            BigDecimal value = quote.gross();
            if (value.signum() == 0) {
                continue;
            }
            BigDecimal share = value.compareTo(gross) == 0 ? remaining
                : remaining.multiply(value).divide(gross, 12, RoundingMode.DOWN);
            entry.setValue(quote.withTax(share));
            remaining = remaining.subtract(share);
            gross = gross.subtract(value);
        }
    }

    double unitPrice() {
        return total.doubleValue() / amount;
    }
}
