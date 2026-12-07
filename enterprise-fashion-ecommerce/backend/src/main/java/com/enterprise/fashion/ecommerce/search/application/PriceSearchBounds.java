package com.enterprise.fashion.ecommerce.search.application;

import java.math.BigDecimal;
import java.util.regex.Pattern;

record PriceSearchBounds(BigDecimal minimum, BigDecimal maximum) {
    private static final Pattern AMOUNT = Pattern.compile("^(?:0|[1-9][0-9]{0,29})(?:\\.[0-9]{1,30})?(?![\\s\\S])");

    static PriceSearchBounds parse(String min, String max, String currency) {
        if (min == null && max == null) {
            if (currency != null) throw new IllegalArgumentException("Unexpected Search currency");
            return null;
        }
        if (!"ZAR".equals(currency)) throw new IllegalArgumentException("Invalid Search currency");
        var minimum = amount(min);
        var maximum = amount(max);
        if (minimum != null && maximum != null && minimum.compareTo(maximum) > 0) {
            throw new IllegalArgumentException("Invalid Search price range");
        }
        return new PriceSearchBounds(minimum, maximum);
    }

    private static BigDecimal amount(String value) {
        if (value == null) return null;
        if (value.length() > 61 || !AMOUNT.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid Search price bound");
        }
        return new BigDecimal(value).stripTrailingZeros();
    }

    boolean includes(BigDecimal amount) {
        return (minimum == null || minimum.compareTo(amount) <= 0)
                && (maximum == null || maximum.compareTo(amount) >= 0);
    }

    String canonicalMinimum() { return minimum == null ? "" : minimum.toPlainString(); }
    String canonicalMaximum() { return maximum == null ? "" : maximum.toPlainString(); }
    @Override public String toString() { return "PriceSearchBounds[redacted]"; }
}
