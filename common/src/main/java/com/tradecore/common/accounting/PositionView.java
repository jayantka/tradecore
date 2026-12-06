package com.tradecore.common.accounting;

/** Read-only row for the positions table. Negative quantity means short. */
public record PositionView(String symbol, long quantity, long avgCostCents, long markCents,
        long unrealizedPnlCents, long realizedPnlCents) {
}
