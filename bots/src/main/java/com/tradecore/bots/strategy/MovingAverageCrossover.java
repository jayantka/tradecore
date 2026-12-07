package com.tradecore.bots.strategy;

import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Trend follower: goes long when the fast moving average crosses above the
 * slow one, and back to flat when it crosses below.
 */
public final class MovingAverageCrossover implements TradingStrategy {

    private final String symbol;
    private final int fastWindow;
    private final int slowWindow;
    private final long quantity;
    private final Deque<Long> prices = new ArrayDeque<>();
    private long fastSum;
    private long slowSum;
    private Boolean fastWasAbove;

    public MovingAverageCrossover(String symbol, int fastWindow, int slowWindow, long quantity) {
        if (fastWindow <= 0 || slowWindow <= fastWindow) {
            throw new IllegalArgumentException("need 0 < fast < slow, got " + fastWindow + "/" + slowWindow);
        }
        this.symbol = symbol;
        this.fastWindow = fastWindow;
        this.slowWindow = slowWindow;
        this.quantity = quantity;
    }

    @Override
    public String name() {
        return "MA crossover " + fastWindow + "/" + slowWindow;
    }

    @Override
    public String symbol() {
        return symbol;
    }

    @Override
    public void onTick(MarketTick tick, OrderSink orders) {
        if (!add(tick.lastCents())) {
            return;
        }
        // Compare sums scaled to the same window length to avoid rounding.
        boolean fastAbove = fastSum * slowWindow > slowSum * fastWindow;
        if (fastWasAbove != null && fastAbove != fastWasAbove) {
            long position = orders.position(symbol);
            if (fastAbove && position < quantity) {
                orders.buyMarket(symbol, quantity - position);
            } else if (!fastAbove && position > 0) {
                orders.sellMarket(symbol, position);
            }
        }
        fastWasAbove = fastAbove;
    }

    /** Adds a price; returns true once the slow window is full. */
    private boolean add(long price) {
        prices.addLast(price);
        fastSum += price;
        slowSum += price;
        if (prices.size() > fastWindow) {
            fastSum -= nthFromEnd(fastWindow);
        }
        if (prices.size() > slowWindow) {
            slowSum -= prices.pollFirst();
        }
        return prices.size() >= slowWindow;
    }

    /** The price that just left the fast window. */
    private long nthFromEnd(int n) {
        var it = prices.descendingIterator();
        long value = 0;
        for (int i = 0; i <= n; i++) {
            value = it.next();
        }
        return value;
    }
}
