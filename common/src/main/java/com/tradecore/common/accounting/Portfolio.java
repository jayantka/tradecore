package com.tradecore.common.accounting;

import com.tradecore.common.model.Side;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Cash, positions and P&amp;L for one trader, built from their own fills.
 * Handles long and short positions with average-cost accounting. All amounts
 * are in cents.
 */
public final class Portfolio {

    private final long startingCashCents;
    private long cashCents;
    private final Map<String, Holding> holdings = new TreeMap<>();

    public Portfolio(long startingCashCents) {
        this.startingCashCents = startingCashCents;
        this.cashCents = startingCashCents;
    }

    /** Applies one of the trader's own fills. Returns the P&amp;L this fill realized (0 if it only opened). */
    public long applyFill(String symbol, Side side, long quantity, long priceCents) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive: " + quantity);
        }
        Holding h = holdings.computeIfAbsent(symbol, s -> new Holding());
        long signed = side == Side.BUY ? quantity : -quantity;
        cashCents -= signed * priceCents;
        if (h.markCents == 0) {
            h.markCents = priceCents;
        }

        if (h.quantity == 0 || Long.signum(h.quantity) == Long.signum(signed)) {
            h.quantity += signed;
            h.basisCents += signed * priceCents;
            return 0;
        }

        // The fill reduces (and maybe flips) the position: realize P&L on the closed part.
        long closing = Long.signum(signed) * Math.min(Math.abs(signed), Math.abs(h.quantity));
        long removedBasis = h.basisCents * Math.abs(closing) / Math.abs(h.quantity);
        long realized = -(closing * priceCents) - removedBasis;
        h.realizedCents += realized;
        h.quantity += closing;
        h.basisCents -= removedBasis;

        long opening = signed - closing;
        if (opening != 0) {
            h.quantity += opening;
            h.basisCents += opening * priceCents;
        }
        return realized;
    }

    /** Signed share count for a symbol: positive long, negative short, 0 flat. */
    public long quantity(String symbol) {
        Holding h = holdings.get(symbol);
        return h == null ? 0 : h.quantity;
    }

    /** Updates the price used to value an open position. */
    public void mark(String symbol, long priceCents) {
        Holding h = holdings.get(symbol);
        if (h != null && priceCents > 0) {
            h.markCents = priceCents;
        }
    }

    public long startingCashCents() {
        return startingCashCents;
    }

    public long cashCents() {
        return cashCents;
    }

    /** Cash plus the market value of every position. */
    public long equityCents() {
        long equity = cashCents;
        for (Holding h : holdings.values()) {
            equity += h.quantity * h.markCents;
        }
        return equity;
    }

    public long realizedPnlCents() {
        return holdings.values().stream().mapToLong(h -> h.realizedCents).sum();
    }

    public long unrealizedPnlCents() {
        return holdings.values().stream().mapToLong(Holding::unrealizedCents).sum();
    }

    public long totalPnlCents() {
        return equityCents() - startingCashCents;
    }

    /** Every symbol the trader has traded, in symbol order. */
    public List<PositionView> positions() {
        List<PositionView> views = new ArrayList<>();
        holdings.forEach((symbol, h) -> views.add(new PositionView(symbol, h.quantity,
                h.quantity == 0 ? 0 : h.basisCents / h.quantity, h.markCents, h.unrealizedCents(),
                h.realizedCents)));
        return views;
    }

    private static final class Holding {
        long quantity;
        long basisCents;
        long realizedCents;
        long markCents;

        long unrealizedCents() {
            return quantity * markCents - basisCents;
        }
    }
}
