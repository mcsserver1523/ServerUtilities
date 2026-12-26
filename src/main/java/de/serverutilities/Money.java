package de.serverutilities;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;

public final class Money {
    private static final DecimalFormat GERMAN = create("#,##0.00", java.util.Locale.GERMANY);
    private static final DecimalFormat ENGLISH = create("#,##0.00", java.util.Locale.US);

    private Money() {}

    private static DecimalFormat create(String pattern, java.util.Locale locale) {
        DecimalFormat format = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(locale));
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format;
    }

    static DecimalFormat formatter(String pattern) {
        return create(pattern, Messages.locale());
    }

    static BigDecimal cents(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.DOWN);
    }

    static BigDecimal parse(String input) {
        return new BigDecimal(Messages.language().equals("de") ? input.replace(',', '.') : input);
    }

    public static String format(double value) {
        return format(BigDecimal.valueOf(value));
    }

    public static String format(BigDecimal value) {
        return (Messages.language().equals("de") ? GERMAN : ENGLISH).format(value);
    }
}
