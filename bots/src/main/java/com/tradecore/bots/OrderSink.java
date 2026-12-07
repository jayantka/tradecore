package com.tradecore.bots;

/**
 * What a strategy can do. The same strategy code runs live (orders go to the
 * exchange) and in a backtest (orders fill against historical bars).
 * Methods return the new order's id.
 */
public interface OrderSink {

    long buyMarket(String symbol, long quantity);

    long sellMarket(String symbol, long quantity);

    long buyLimit(String symbol, long quantity, long limitPriceCents);

    long sellLimit(String symbol, long quantity, long limitPriceCents);

    void cancel(String symbol, long orderId);

    /** Filled position: positive long, negative short. Excludes orders still working. */
    long position(String symbol);

    long cashCents();
}
