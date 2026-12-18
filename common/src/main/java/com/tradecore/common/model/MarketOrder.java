package com.tradecore.common.model;

/**
 * Trades at whatever the best opposite price is; never rests on the book.
 *
 * <p>The exchange may attach a <b>protection price</b>: the worst price the
 * order may trade at (highest for a buy, lowest for a sell). A market buy holds
 * cash for its quantity at that price, so without the cap a buy that walked up
 * a thin book could fill at a price its hold does not cover. Clients never set
 * it; the server adds it with {@link #withProtection} after checking the
 * signature. Zero means no protection.
 */
public class MarketOrder extends Order {

    private static final long serialVersionUID = 1L;

    /** Worst acceptable price in cents, or 0 for none. Older clients serialize without it, which reads as 0. */
    private final long protectionPriceCents;

    public MarketOrder(long orderId, String traderId, String symbol, Side side, long quantity, long timestampMillis) {
        this(orderId, traderId, symbol, side, quantity, timestampMillis, 0);
    }

    public MarketOrder(long orderId, String traderId, String symbol, Side side, long quantity, long timestampMillis,
            long protectionPriceCents) {
        super(orderId, traderId, symbol, side, quantity, timestampMillis);
        if (protectionPriceCents < 0) {
            throw new IllegalArgumentException("protection price cannot be negative: " + protectionPriceCents);
        }
        this.protectionPriceCents = protectionPriceCents;
    }

    /** A copy of this (unfilled) order that never trades beyond the given price. */
    public MarketOrder withProtection(long priceCents) {
        if (getFilledQuantity() != 0) {
            throw new IllegalStateException("cannot re-price an order that has traded");
        }
        return new MarketOrder(getOrderId(), getTraderId(), getSymbol(), getSide(), getQuantity(),
                getTimestampMillis(), priceCents);
    }

    public long getProtectionPriceCents() {
        return protectionPriceCents;
    }

    @Override
    public boolean canTradeAt(long priceCents) {
        if (protectionPriceCents == 0) {
            return true;
        }
        return getSide() == Side.BUY ? priceCents <= protectionPriceCents : priceCents >= protectionPriceCents;
    }

    @Override
    public String toString() {
        return "Market " + getSide() + " " + getQuantity() + " " + getSymbol()
                + (protectionPriceCents > 0 ? " (protected at " + Prices.format(protectionPriceCents) + ")" : "")
                + " (#" + getOrderId() + ")";
    }
}
