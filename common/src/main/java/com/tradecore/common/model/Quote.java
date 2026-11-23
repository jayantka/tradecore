package com.tradecore.common.model;

import java.io.Serializable;

/**
 * Top-of-book snapshot published on a timer. A price of 0 means "none"
 * (for example, an empty bid side).
 */
public record Quote(
        String symbol,
        long bestBidCents,
        long bestAskCents,
        long lastPriceCents,
        long volume,
        long timestampMillis) implements Serializable {
}
