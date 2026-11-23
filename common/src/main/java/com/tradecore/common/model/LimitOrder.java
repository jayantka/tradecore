package com.tradecore.common.model;

/** Trades only at its limit price or better. */
public class LimitOrder extends Order {

    private static final long serialVersionUID = 1L;

    private final long limitPriceCents;

    public LimitOrder(long orderId, String traderId, String symbol, Side side, long quantity,
            long limitPriceCents, long timestampMillis) {
        super(orderId, traderId, symbol, side, quantity, timestampMillis);
        if (limitPriceCents <= 0) {
            throw new IllegalArgumentException("limit price must be positive: " + limitPriceCents);
        }
        this.limitPriceCents = limitPriceCents;
    }

    public long getLimitPriceCents() {
        return limitPriceCents;
    }

    @Override
    public boolean canTradeAt(long priceCents) {
        return getSide() == Side.BUY ? priceCents <= limitPriceCents : priceCents >= limitPriceCents;
    }

    @Override
    public String toString() {
        return "Limit " + getSide() + " " + getQuantity() + " " + getSymbol() + " @ " + Prices.format(limitPriceCents)
                + " (#" + getOrderId() + ")";
    }
}
