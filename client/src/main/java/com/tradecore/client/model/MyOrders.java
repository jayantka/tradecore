package com.tradecore.client.model;

import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.OrderAck;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The trader's own working orders, kept in step with acks and fills. */
public final class MyOrders {

    public enum Status { PENDING, OPEN, CANCELLING }

    /** One working order; price is 0 for market orders. */
    public record Row(long orderId, String symbol, Side side, boolean market, long quantity, long filled,
            long priceCents, Status status) {

        public long remaining() {
            return quantity - filled;
        }
    }

    private final Map<Long, Row> rows = new LinkedHashMap<>();

    public void placed(long orderId, String symbol, Side side, boolean market, long quantity, long priceCents) {
        rows.put(orderId, new Row(orderId, symbol, side, market, quantity, 0, priceCents, Status.PENDING));
    }

    /**
     * Applies an ack. Returns a message for the status bar when the ack is a
     * rejection or confirms a cancel, otherwise null.
     */
    public String onAck(OrderAck ack) {
        Row row = rows.get(ack.orderId());
        if (row == null) {
            return null;
        }
        if (row.status() == Status.CANCELLING) {
            if (ack.accepted()) {
                rows.remove(ack.orderId());
                return "Order " + ack.orderId() + " cancelled";
            }
            rows.put(ack.orderId(), withStatus(row, Status.OPEN));
            return "Cancel failed for order " + ack.orderId() + ": " + ack.reason();
        }
        if (!ack.accepted()) {
            rows.remove(ack.orderId());
            return "Order " + ack.orderId() + " rejected: " + ack.reason();
        }
        if (row.status() == Status.PENDING) {
            rows.put(ack.orderId(), withStatus(row, Status.OPEN));
        }
        return null;
    }

    /** Applies a trade if it filled one of our orders; returns the matching row before the fill, or null. */
    public Row onTrade(Trade trade, String traderId) {
        long orderId = traderId.equals(trade.buyerId()) ? trade.buyOrderId()
                : traderId.equals(trade.sellerId()) ? trade.sellOrderId() : 0;
        Row row = orderId == 0 ? null : rows.get(orderId);
        if (row == null) {
            return null;
        }
        long filled = Math.min(row.quantity(), row.filled() + trade.quantity());
        if (filled == row.quantity()) {
            rows.remove(orderId);
        } else {
            rows.put(orderId, new Row(row.orderId(), row.symbol(), row.side(), row.market(), row.quantity(), filled,
                    row.priceCents(), row.status()));
        }
        return row;
    }

    /** Marks an order as cancel-requested; returns false if it is not cancellable. */
    public boolean cancelRequested(long orderId) {
        Row row = rows.get(orderId);
        if (row == null || row.status() != Status.OPEN) {
            return false;
        }
        rows.put(orderId, withStatus(row, Status.CANCELLING));
        return true;
    }

    public List<Row> rows() {
        return new ArrayList<>(rows.values());
    }

    private static Row withStatus(Row row, Status status) {
        return new Row(row.orderId(), row.symbol(), row.side(), row.market(), row.quantity(), row.filled(),
                row.priceCents(), status);
    }
}
