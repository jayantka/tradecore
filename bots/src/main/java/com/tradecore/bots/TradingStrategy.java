package com.tradecore.bots;

/**
 * A trading bot's decision logic. Implementations are called from one thread
 * at a time, so they can keep plain (non-thread-safe) state.
 */
public interface TradingStrategy {

    /** Short name for tables and logs, for example "MA crossover 20/80". */
    String name();

    /** The symbol this strategy trades. Ticks for other symbols are not delivered. */
    String symbol();

    /** Called on every price update for {@link #symbol()}. */
    void onTick(MarketTick tick, OrderSink orders);

    /** Called when one of this strategy's orders trades. */
    default void onFill(Fill fill, OrderSink orders) {
    }
}
