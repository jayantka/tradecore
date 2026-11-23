package com.tradecore.common.model;

import java.io.Serializable;
import java.util.Objects;

/**
 * Base class for every order. DRAFT shared contract: agree changes as a team.
 *
 * <p>The engine owns {@code filledQuantity}; nothing else should change it.
 */
public abstract class Order implements Serializable {

    private static final long serialVersionUID = 1L;

    private final long orderId;
    private final String traderId;
    private final String symbol;
    private final Side side;
    private final long quantity;
    private final long timestampMillis;
    private long filledQuantity;

    protected Order(long orderId, String traderId, String symbol, Side side, long quantity, long timestampMillis) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive: " + quantity);
        }
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        this.orderId = orderId;
        this.traderId = Objects.requireNonNull(traderId, "traderId");
        this.symbol = symbol;
        this.side = Objects.requireNonNull(side, "side");
        this.quantity = quantity;
        this.timestampMillis = timestampMillis;
    }

    /** True if this order may trade at the given price (in cents). */
    public abstract boolean canTradeAt(long priceCents);

    public long getOrderId() {
        return orderId;
    }

    public String getTraderId() {
        return traderId;
    }

    public String getSymbol() {
        return symbol;
    }

    public Side getSide() {
        return side;
    }

    public long getQuantity() {
        return quantity;
    }

    public long getTimestampMillis() {
        return timestampMillis;
    }

    public long getFilledQuantity() {
        return filledQuantity;
    }

    public long getRemainingQuantity() {
        return quantity - filledQuantity;
    }

    public boolean isFilled() {
        return filledQuantity == quantity;
    }

    /** Records a fill. Called by the matching engine only. */
    public void fill(long fillQuantity) {
        if (fillQuantity <= 0 || fillQuantity > getRemainingQuantity()) {
            throw new IllegalArgumentException(
                    "bad fill " + fillQuantity + " for order " + orderId + " with " + getRemainingQuantity() + " left");
        }
        filledQuantity += fillQuantity;
    }
}
