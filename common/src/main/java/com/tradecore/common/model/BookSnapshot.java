package com.tradecore.common.model;

import java.io.Serializable;
import java.util.List;

/**
 * Top levels of one symbol's order book. Bids are sorted best (highest) first,
 * asks best (lowest) first. DRAFT shared contract: agree changes as a team.
 */
public record BookSnapshot(String symbol, List<BookLevel> bids, List<BookLevel> asks, long timestampMillis)
        implements Serializable {

    public BookSnapshot {
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }
}
