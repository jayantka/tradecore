package com.tradecore.server.account;

import java.util.Map;

/** A consistent, read-only copy of one trader's balances, including what open orders hold. */
public record AccountSnapshot(String traderId, long cashCents, Map<String, Long> shares, long reservedCashCents,
        Map<String, Long> reservedShares) {

    public long shares(String symbol) {
        return shares.getOrDefault(symbol, 0L);
    }

    public long availableCashCents() {
        return cashCents - reservedCashCents;
    }

    public long availableShares(String symbol) {
        return shares(symbol) - reservedShares.getOrDefault(symbol, 0L);
    }
}
