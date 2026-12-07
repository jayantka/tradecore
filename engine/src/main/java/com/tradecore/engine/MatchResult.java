package com.tradecore.engine;

import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import java.util.List;

/**
 * The outcome of submitting one order. Immutable, so it is safe to hand from
 * the matching thread to the server's threads.
 *
 * <p>{@code filledQuantity + restingQuantity + cancelledQuantity} always equals
 * the order's original quantity. The server uses {@code cancelledQuantity} to
 * release funds it held for the part of a market order that found no liquidity.
 *
 * @param trades the trades this order caused, in the order they happened
 */
public record MatchResult(
        long orderId,
        String traderId,
        String symbol,
        Side side,
        OrderStatus status,
        long filledQuantity,
        long restingQuantity,
        long cancelledQuantity,
        List<Trade> trades) {

    public MatchResult {
        trades = List.copyOf(trades);
    }

    /** Volume-weighted average fill price in cents, or 0 if nothing traded. */
    public long averagePriceCents() {
        if (filledQuantity == 0) {
            return 0;
        }
        long notional = trades.stream().mapToLong(t -> t.priceCents() * t.quantity()).sum();
        return Math.round((double) notional / filledQuantity);
    }
}
