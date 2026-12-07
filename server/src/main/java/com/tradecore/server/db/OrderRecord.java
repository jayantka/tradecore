package com.tradecore.server.db;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Side;

/**
 * One row of {@code orders}: every order the exchange accepted, with the
 * client's signature, kept as the audit trail that the trader really sent it.
 */
public record OrderRecord(
        long orderId,
        String traderId,
        String symbol,
        Side side,
        Type type,
        long quantity,
        long limitPriceCents,
        long timestampMillis,
        byte[] signature,
        Status status,
        long filledQuantity) {

    public enum Type { LIMIT, MARKET }

    /** OPEN: working (may be partly filled). The rest are final. */
    public enum Status { OPEN, FILLED, CANCELLED, EXPIRED }

    /** A newly accepted order; limit price is 0 for market orders. */
    public static OrderRecord accepted(Order order, byte[] signature) {
        boolean limit = order instanceof LimitOrder;
        return new OrderRecord(order.getOrderId(), order.getTraderId(), order.getSymbol(), order.getSide(),
                limit ? Type.LIMIT : Type.MARKET, order.getQuantity(),
                limit ? ((LimitOrder) order).getLimitPriceCents() : 0, order.getTimestampMillis(), signature,
                Status.OPEN, 0);
    }
}
