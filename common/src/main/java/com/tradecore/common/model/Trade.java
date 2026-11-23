package com.tradecore.common.model;

import java.io.Serializable;

/** One executed trade. Immutable; broadcast to every client and settled in the database. */
public record Trade(
        long tradeId,
        String symbol,
        long buyOrderId,
        long sellOrderId,
        String buyerId,
        String sellerId,
        long priceCents,
        long quantity,
        long timestampMillis) implements Serializable {
}
