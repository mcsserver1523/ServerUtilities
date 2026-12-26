package de.serverutilities;

import java.math.BigDecimal;

record PriceLimits(double minimum, double maximum) {
    private static final BigDecimal CENT = new BigDecimal("0.01");

    static PriceLimits from(double base, double absoluteFloor, double minPercent, double maxPercent) {
        double floor = Math.max(absoluteFloor, base * (Math.clamp(minPercent, 0, 100) / 100));
        double ceiling = maxPercent >= 100 ? Math.max(floor, base * (maxPercent / 100)) : Double.POSITIVE_INFINITY;
        return new PriceLimits(floor, ceiling);
    }

    double clamp(double price) {
        return Math.clamp(price, minimum, maximum);
    }

    // Decimal arithmetic keeps repeated one-cent steps reversible at checkout.
    static double step(double current, double proposed) {
        if (proposed == current || Math.abs(proposed - current) >= 0.01) {
            return proposed;
        }
        BigDecimal value = BigDecimal.valueOf(current);
        return (proposed > current ? value.add(CENT) : value.subtract(CENT)).doubleValue();
    }

    double stabilize(double price, double base, double factor, long periods) {
        double target = clamp(base);
        double current = clamp(price);
        if (factor <= 0 || current == target || periods <= 0) {
            return current;
        }
        // Once the percentage move falls below a cent, all remaining moves are linear.
        while (periods > 0 && current != target) {
            double delta = (target - current) * factor;
            if (Math.abs(delta) < 0.01) {
                double distance = CENT.multiply(BigDecimal.valueOf(periods)).doubleValue();
                return current < target ? Math.min(target, current + distance) : Math.max(target, current - distance);
            }
            double next = current + delta;
            if (next == current) {
                break;
            }
            current = next;
            periods--;
        }
        return clamp(current);
    }
}
