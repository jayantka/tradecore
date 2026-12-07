package com.tradecore.bots.strategy;

import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;
import java.util.Random;

/**
 * Random trader: on some ticks sends a market order of random side and size,
 * within a position limit. A baseline to compare real strategies against, and
 * a source of flow in the live market.
 */
public final class NoiseTrader implements TradingStrategy {

    private final String symbol;
    private final double tradeProbability;
    private final long maxOrderSize;
    private final long maxPosition;
    private final Random random;

    public NoiseTrader(String symbol, double tradeProbability, long maxOrderSize, long maxPosition, long seed) {
        this.symbol = symbol;
        this.tradeProbability = tradeProbability;
        this.maxOrderSize = maxOrderSize;
        this.maxPosition = maxPosition;
        this.random = new Random(seed);
    }

    @Override
    public String name() {
        return "Noise trader";
    }

    @Override
    public String symbol() {
        return symbol;
    }

    @Override
    public void onTick(MarketTick tick, OrderSink orders) {
        if (random.nextDouble() >= tradeProbability) {
            return;
        }
        long size = (1 + random.nextInt((int) Math.max(1, maxOrderSize / 10))) * 10L;
        long position = orders.position(symbol);
        boolean buy = random.nextBoolean();
        if (buy && position + size <= maxPosition) {
            orders.buyMarket(symbol, size);
        } else if (!buy && position - size >= -maxPosition) {
            orders.sellMarket(symbol, size);
        }
    }
}
