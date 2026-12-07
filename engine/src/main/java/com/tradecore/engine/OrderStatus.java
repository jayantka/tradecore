package com.tradecore.engine;

/** What happened to an incoming order once the engine matched it. */
public enum OrderStatus {

    /** Traded its whole quantity. */
    FILLED,

    /** Traded part of its quantity; the rest is resting on the book. */
    PARTIALLY_FILLED,

    /** Traded nothing yet; all of it is resting on the book. */
    RESTING,

    /**
     * A market order that ran out of liquidity: whatever did not trade was
     * dropped instead of resting (see {@link MatchResult#cancelledQuantity()}).
     */
    CANCELLED
}
