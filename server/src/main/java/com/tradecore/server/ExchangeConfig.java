package com.tradecore.server;

import com.tradecore.common.model.Prices;
import com.tradecore.common.protocol.Message;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Exchange settings. Defaults match the client's simulated market: four
 * symbols, and every new trader starts with $100,000 and 1,000 shares of each.
 *
 * @param referencePricesCents listed symbols in display order, each with the
 *                             price used before its first trade
 */
public record ExchangeConfig(
        int port,
        Path databaseFile,
        Map<String, Long> referencePricesCents,
        long startingCashCents,
        long startingShares) {

    public ExchangeConfig {
        referencePricesCents = Collections.unmodifiableMap(new LinkedHashMap<>(referencePricesCents));
    }

    public static ExchangeConfig defaults() {
        Map<String, Long> prices = new LinkedHashMap<>();
        prices.put("AAPL", Prices.parse("234.50"));
        prices.put("MSFT", Prices.parse("418.20"));
        prices.put("NVDA", Prices.parse("182.75"));
        prices.put("TSLA", Prices.parse("346.10"));
        return new ExchangeConfig(Message.DEFAULT_PORT, Path.of("tradecore.db"), prices, 100_000_00L, 1_000L);
    }

    /** Defaults, overridden by {@code --port N} and {@code --db FILE}. */
    public static ExchangeConfig fromArgs(String[] args) {
        ExchangeConfig config = defaults();
        int port = config.port();
        Path db = config.databaseFile();
        for (int i = 0; i + 1 < args.length; i++) {
            switch (args[i]) {
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--db" -> db = Path.of(args[++i]);
                default -> { }
            }
        }
        return new ExchangeConfig(port, db, config.referencePricesCents(), config.startingCashCents(),
                config.startingShares());
    }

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
