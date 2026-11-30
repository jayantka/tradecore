package com.tradecore.client.ui;

import com.tradecore.common.model.Prices;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Display formatting for cents, quantities and times. */
public final class Formats {

    private static final NumberFormat MONEY = NumberFormat.getCurrencyInstance(Locale.US);
    private static final NumberFormat COUNT = NumberFormat.getIntegerInstance(Locale.US);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    private Formats() {
    }

    public static String price(long cents) {
        return cents == 0 ? "-" : Prices.format(cents);
    }

    public static String money(long cents) {
        return MONEY.format(cents / 100.0);
    }

    public static String signedMoney(long cents) {
        return (cents > 0 ? "+" : "") + MONEY.format(cents / 100.0);
    }

    public static String quantity(long quantity) {
        return COUNT.format(quantity);
    }

    public static String time(long millis) {
        return TIME.format(Instant.ofEpochMilli(millis));
    }

    public static String percent(long changeCents, long baseCents) {
        if (baseCents == 0) {
            return "";
        }
        return String.format(Locale.US, "%+.2f%%", changeCents * 100.0 / baseCents);
    }
}
