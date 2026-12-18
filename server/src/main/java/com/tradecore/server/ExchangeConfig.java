package com.tradecore.server;

import com.tradecore.common.model.Prices;
import com.tradecore.common.protocol.Message;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Exchange settings. Defaults match the client's simulated market: four
 * symbols, and every new trader starts with $100,000 and 1,000 shares of each.
 *
 * @param referencePricesCents listed symbols in display order, each with the
 *                             price used before its first trade
 * @param matcherThreads       size of the engine's shared matching pool, or
 *                             {@link #AUTO_THREADS} for one per CPU core
 */
public record ExchangeConfig(
        int port,
        Path databaseFile,
        Map<String, Long> referencePricesCents,
        long startingCashCents,
        long startingShares,
        int matcherThreads) {

    /** Let the engine pick: one matching thread per CPU core, at most one per symbol. */
    public static final int AUTO_THREADS = 0;

    public ExchangeConfig {
        referencePricesCents = Collections.unmodifiableMap(new LinkedHashMap<>(referencePricesCents));
        if (matcherThreads < 0) {
            throw new IllegalArgumentException("matcher threads must be at least 1 (or 0 for automatic)");
        }
    }

    /** Settings with the automatic matching thread count. */
    public ExchangeConfig(int port, Path databaseFile, Map<String, Long> referencePricesCents,
            long startingCashCents, long startingShares) {
        this(port, databaseFile, referencePricesCents, startingCashCents, startingShares, AUTO_THREADS);
    }

    public static ExchangeConfig defaults() {
        Map<String, Long> prices = new LinkedHashMap<>();
        prices.put("AAPL", Prices.parse("234.50"));
        prices.put("MSFT", Prices.parse("418.20"));
        prices.put("NVDA", Prices.parse("182.75"));
        prices.put("TSLA", Prices.parse("346.10"));
        return new ExchangeConfig(Message.DEFAULT_PORT, Path.of("tradecore.db"), prices, 100_000_00L, 1_000L);
    }

    /**
     * Defaults, overridden by {@code --port N}, {@code --db FILE}, {@code --symbols FILE}
     * and {@code --matcher-threads N}.
     */
    public static ExchangeConfig fromArgs(String[] args) throws IOException {
        ExchangeConfig config = defaults();
        int port = config.port();
        Path db = config.databaseFile();
        Map<String, Long> prices = config.referencePricesCents();
        int matcherThreads = config.matcherThreads();
        for (int i = 0; i + 1 < args.length; i++) {
            switch (args[i]) {
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--db" -> db = Path.of(args[++i]);
                case "--symbols" -> prices = readSymbols(Path.of(args[++i]));
                case "--matcher-threads" -> {
                    matcherThreads = Integer.parseInt(args[++i]);
                    if (matcherThreads < 1) {
                        throw new IllegalArgumentException("--matcher-threads must be at least 1");
                    }
                }
                default -> { }
            }
        }
        return new ExchangeConfig(port, db, prices, config.startingCashCents(), config.startingShares(),
                matcherThreads);
    }

    /**
     * Reads the listed symbols from a CSV file of {@code SYMBOL,PRICE} lines
     * (price in dollars, the reference price before the first trade). Blank
     * lines and lines starting with {@code #} are skipped. The file's order is
     * the display order.
     *
     * @throws IllegalArgumentException naming the line, for a bad symbol or price or a repeat
     */
    public static Map<String, Long> readSymbols(Path file) throws IOException {
        Map<String, Long> prices = new LinkedHashMap<>();
        List<String> lines = Files.readAllLines(file);
        for (int n = 1; n <= lines.size(); n++) {
            String line = lines.get(n - 1).strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] parts = line.split(",");
            String where = file.getFileName() + " line " + n + ": ";
            if (parts.length != 2) {
                throw new IllegalArgumentException(where + "expected SYMBOL,PRICE");
            }
            String symbol = parts[0].strip().toUpperCase(Locale.ROOT);
            if (!SYMBOL.matcher(symbol).matches()) {
                throw new IllegalArgumentException(where + "symbol must be 1 to 10 letters, digits or '.'");
            }
            long price;
            try {
                price = Prices.parse(parts[1].strip());
            } catch (RuntimeException e) {
                throw new IllegalArgumentException(where + "bad price " + parts[1].strip());
            }
            if (price <= 0) {
                throw new IllegalArgumentException(where + "price must be positive");
            }
            if (prices.putIfAbsent(symbol, price) != null) {
                throw new IllegalArgumentException(where + symbol + " is listed twice");
            }
        }
        if (prices.isEmpty()) {
            throw new IllegalArgumentException(file + " lists no symbols");
        }
        return prices;
    }

    private static final Pattern SYMBOL = Pattern.compile("[A-Z0-9.]{1,10}");

    public List<String> symbols() {
        return List.copyOf(referencePricesCents.keySet());
    }

    public boolean isListed(String symbol) {
        return referencePricesCents.containsKey(symbol);
    }

    /** Starting holdings for a new trader. */
    public Map<String, Long> startingHoldings() {
        Map<String, Long> holdings = new LinkedHashMap<>();
        symbols().forEach(symbol -> holdings.put(symbol, startingShares));
        return holdings;
    }
}
