package com.tradecore.common.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Prices are stored everywhere as {@code long} cents so that comparisons and
 * TreeMap keys are exact. Convert only at the edges (GUI, CSV, JSON).
 */
public final class Prices {

    private Prices() {
    }

    /** Parses a dollar string such as "101.25" into cents (10125). */
    public static long parse(String dollars) {
        BigDecimal value = new BigDecimal(dollars.trim());
        return value.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact();
    }

    /** Formats cents (10125) as a dollar string ("101.25"). */
    public static String format(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }
}
