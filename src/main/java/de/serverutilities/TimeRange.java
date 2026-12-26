package de.serverutilities;

import static de.serverutilities.Messages.text;

public enum TimeRange {
    DAY(86_400_000L),
    MONTH(2_592_000_000L),
    YEAR(31_536_000_000L),
    ALL(Long.MAX_VALUE);

    private final long millis;

    TimeRange(long millis) {
        this.millis = millis;
    }

    public String label() {
        return text("chart." + name());
    }

    public long millis() {
        return millis;
    }

    public TimeRange next() {
        TimeRange[] values = values();
        return values[(ordinal() + 1) % values.length];
    }
}
