package com.tradecore.server.account;

import java.util.Map;

/** A consistent, read-only copy of one trader's balances. */
public record AccountSnapshot(String traderId, long cashCents, Map<String, Long> shares) {

    public long shares(String symbol) {
        return shares.getOrDefault(symbol, 0L);
    }
}
