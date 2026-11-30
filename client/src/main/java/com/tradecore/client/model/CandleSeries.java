package com.tradecore.client.model;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Rolls trades up into fixed-width OHLC candles, keeping the most recent ones. */
public final class CandleSeries {

    /** One candle; prices in cents. */
    public record Candle(long startMillis, long open, long high, long low, long close, long volume) {

        Candle with(long priceCents, long quantity) {
            return new Candle(startMillis, open, Math.max(high, priceCents), Math.min(low, priceCents), priceCents,
                    volume + quantity);
        }
    }

    private final long bucketMillis;
    private final int maxCandles;
    private final Deque<Candle> candles = new ArrayDeque<>();

    public CandleSeries(long bucketMillis, int maxCandles) {
        this.bucketMillis = bucketMillis;
        this.maxCandles = maxCandles;
    }

    /** Adds a trade. Trades older than the current candle are ignored. */
    public void add(long timeMillis, long priceCents, long quantity) {
        long start = timeMillis - Math.floorMod(timeMillis, bucketMillis);
        Candle last = candles.peekLast();
        if (last != null && start == last.startMillis()) {
            candles.pollLast();
            candles.addLast(last.with(priceCents, quantity));
        } else if (last == null || start > last.startMillis()) {
            candles.addLast(new Candle(start, priceCents, priceCents, priceCents, priceCents, quantity));
            if (candles.size() > maxCandles) {
                candles.pollFirst();
            }
        }
    }

    public List<Candle> candles() {
        return new ArrayList<>(candles);
    }

    public long bucketMillis() {
        return bucketMillis;
    }
}
