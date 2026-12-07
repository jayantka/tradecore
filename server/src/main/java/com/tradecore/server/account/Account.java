package com.tradecore.server.account;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Live balances for one trader. Every field is guarded by {@link #lock()};
 * {@link AccountBook} takes the locks, always in trader-id order.
 */
public final class Account {

    private final String traderId;
    private final ReentrantLock lock = new ReentrantLock();
    private long cashCents;
    private final Map<String, Long> shares = new HashMap<>();

    Account(String traderId, long cashCents, Map<String, Long> shares) {
        this.traderId = traderId;
        this.cashCents = cashCents;
        this.shares.putAll(shares);
    }

    public String traderId() {
        return traderId;
    }

    ReentrantLock lock() {
        return lock;
    }

    long cashCents() {
        return cashCents;
    }

    long shares(String symbol) {
        return shares.getOrDefault(symbol, 0L);
    }

    void addCash(long deltaCents) {
        cashCents = Math.addExact(cashCents, deltaCents);
        assert cashCents >= 0 : traderId + " cash went negative: " + cashCents;
    }

    void addShares(String symbol, long delta) {
        long now = Math.addExact(shares(symbol), delta);
        assert now >= 0 : traderId + " " + symbol + " shares went negative: " + now;
        shares.put(symbol, now);
    }

    AccountSnapshot snapshot() {
        return new AccountSnapshot(traderId, cashCents, Map.copyOf(shares));
    }
}
