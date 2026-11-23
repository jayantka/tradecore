package com.tradecore.common.model;

/** Trades at whatever the best opposite price is; never rests on the book. */
public class MarketOrder extends Order {

    private static final long serialVersionUID = 1L;

    public MarketOrder(long orderId, String traderId, String symbol, Side side, long quantity, long timestampMillis) {
        super(orderId, traderId, symbol, side, quantity, timestampMillis);
    }

    @Override
    public boolean canTradeAt(long priceCents) {
        return true;
    }

    @Override
    public String toString() {
        return "Market " + getSide() + " " + getQuantity() + " " + getSymbol() + " (#" + getOrderId() + ")";
    }
}
