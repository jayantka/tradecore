package com.tradecore.common.model;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * The company behind each ticker symbol ("AAPL" is Apple), read once from
 * {@code company-names.properties} on the classpath. Tickers are short and
 * cryptic, so the client shows the name next to them.
 */
public final class CompanyNames {

    private static final Properties NAMES = load();

    private CompanyNames() {
    }

    /** The company's name, or an empty string for a symbol with no name on file. */
    public static String of(String symbol) {
        return symbol == null ? "" : NAMES.getProperty(symbol, "");
    }

    /** "AAPL · Apple", or just "AAPL" when the name is unknown. */
    public static String label(String symbol) {
        String name = of(symbol);
        return name.isEmpty() ? symbol : symbol + "  ·  " + name;
    }

    private static Properties load() {
        Properties names = new Properties();
        try (InputStream in = CompanyNames.class.getResourceAsStream("company-names.properties")) {
            if (in != null) {
                try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    names.load(reader);
                }
            }
        } catch (IOException e) {
            // Names are a nicety: without the file, symbols are shown alone.
        }
        return names;
    }
}
