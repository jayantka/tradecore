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

    /**
     * The demo line-up: a market maker and a noise trader on every symbol, so
     * each one always has a market and keeps trading, plus two trend followers
     * and the ML bot.
     */
    public static BotRunner demoFleet(Supplier<ExchangeGateway> connections) {
        return new BotRunner()
                .add("mm-aapl", new MarketMaker("AAPL", 100, 500, 8), connections.get())
                .add("mm-msft", new MarketMaker("MSFT", 100, 500, 8), connections.get())
                .add("mm-nvda", new MarketMaker("NVDA", 100, 500, 8), connections.get())
                .add("mm-tsla", new MarketMaker("TSLA", 100, 500, 8), connections.get())
                .add("trend-nvda", new MovingAverageCrossover("NVDA", 20, 80, 200), connections.get())
                .add("trend-tsla", new MovingAverageCrossover("TSLA", 30, 120, 100), connections.get())
                .add("noise-aapl", new NoiseTrader("AAPL", 0.10, 80, 400, 23), connections.get())
                .add("noise-msft", new NoiseTrader("MSFT", 0.15, 100, 600, 11), connections.get())
                .add("noise-nvda", new NoiseTrader("NVDA", 0.12, 100, 500, 31), connections.get())
                .add("noise-tsla", new NoiseTrader("TSLA", 0.12, 100, 500, 47), connections.get())
                .add("ml-aapl", RegressionBot.forLiveQuotes("AAPL", 100), connections.get());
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
