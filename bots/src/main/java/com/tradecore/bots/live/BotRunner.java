package com.tradecore.bots.live;

import com.tradecore.bots.TradingStrategy;
import com.tradecore.bots.ml.RegressionBot;
import com.tradecore.bots.strategy.MarketMaker;
import com.tradecore.bots.strategy.MovingAverageCrossover;
import com.tradecore.bots.strategy.NoiseTrader;
import com.tradecore.common.gateway.ExchangeGateway;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/** Starts and stops a group of live bots, each on its own exchange connection. */
public final class BotRunner {

    public static final long BOT_STARTING_CASH_CENTS = 100_000_00L;

    private final List<LiveBot> bots = new ArrayList<>();

    /** Adds a bot with its own connection from {@code connections}. */
    public BotRunner add(String botId, TradingStrategy strategy, ExchangeGateway connection) {
        bots.add(new LiveBot(botId, strategy, connection, BOT_STARTING_CASH_CENTS));
        return this;
    }

    /** The client's default symbols, with the bot settings the demo was tuned on. */
    private static final List<String> DEFAULT_SYMBOLS = List.of("AAPL", "MSFT", "NVDA", "TSLA");

    /**
     * The demo line-up on the four default symbols: a market maker and a noise
     * trader on every symbol, so each one always has a market and keeps
     * trading, plus two trend followers and the ML bot.
     */
    public static BotRunner demoFleet(Supplier<ExchangeGateway> connections) {
        return demoFleet(DEFAULT_SYMBOLS, connections);
    }

    /**
     * The demo line-up for whatever the exchange lists: a market maker and a
     * noise trader on every symbol, plus the trend followers and ML bot on the
     * default symbols that are listed. Two connections per symbol, so very long
     * symbol lists are better run with {@code --no-bots} and a few bots of your own.
     */
    public static BotRunner demoFleet(List<String> symbols, Supplier<ExchangeGateway> connections) {
        BotRunner runner = new BotRunner();
        for (String symbol : symbols) {
            runner.add("mm-" + symbol.toLowerCase(Locale.ROOT), new MarketMaker(symbol, 100, 500, 8),
                    connections.get());
        }
        if (symbols.contains("NVDA")) {
            runner.add("trend-nvda", new MovingAverageCrossover("NVDA", 20, 80, 200), connections.get());
        }
        if (symbols.contains("TSLA")) {
            runner.add("trend-tsla", new MovingAverageCrossover("TSLA", 30, 120, 100), connections.get());
        }
        for (int i = 0; i < symbols.size(); i++) {
            String symbol = symbols.get(i);
            TradingStrategy noise = switch (symbol) {
                case "AAPL" -> new NoiseTrader("AAPL", 0.10, 80, 400, 23);
                case "MSFT" -> new NoiseTrader("MSFT", 0.15, 100, 600, 11);
                case "NVDA" -> new NoiseTrader("NVDA", 0.12, 100, 500, 31);
                case "TSLA" -> new NoiseTrader("TSLA", 0.12, 100, 500, 47);
                default -> new NoiseTrader(symbol, 0.12, 100, 500, 101L + i);
            };
            runner.add("noise-" + symbol.toLowerCase(Locale.ROOT), noise, connections.get());
        }
        if (symbols.contains("AAPL")) {
            runner.add("ml-aapl", RegressionBot.forLiveQuotes("AAPL", 100), connections.get());
        }
        return runner;
    }

    public void startAll() throws IOException {
        for (LiveBot bot : bots) {
            bot.start();
        }
    }

    public void stopAll() {
        bots.forEach(LiveBot::stop);
    }

    /** Current stats, best P&amp;L first (the leaderboard order). */
    public List<BotStats> leaderboard() {
        return bots.stream().map(LiveBot::stats)
                .sorted(Comparator.comparingLong(BotStats::pnlCents).reversed())
                .toList();
    }
}
