package com.tradecore.server.account;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Live balances for one trader. Every field is guarded by {@link #lock()};
 * {@link AccountBook} takes the locks, always in trader-id order.
 *
 * <p>Reserved amounts are held for open orders: cash for buys, shares for
 * sells. Only the rest is available to new orders, so the orders a trader has
 * working can always all be paid for.
 */
public final class Account {

    private final String traderId;
    private final ReentrantLock lock = new ReentrantLock();
    private long cashCents;
    private long reservedCashCents;
    private final Map<String, Long> shares = new HashMap<>();
    private final Map<String, Long> reservedShares = new HashMap<>();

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

    long availableCashCents() {
        return cashCents - reservedCashCents;
    }

    long shares(String symbol) {
        return shares.getOrDefault(symbol, 0L);
    }

    long availableShares(String symbol) {
        return shares(symbol) - reservedShares.getOrDefault(symbol, 0L);
    }

    void addCash(long deltaCents) {
        cashCents = Math.addExact(cashCents, deltaCents);
        checkInvariants();
    }

    void addShares(String symbol, long delta) {
        shares.put(symbol, Math.addExact(shares(symbol), delta));
        checkInvariants();
    }

    void reserveCash(long deltaCents) {
        reservedCashCents = Math.addExact(reservedCashCents, deltaCents);
        checkInvariants();
    }

    void reserveShares(String symbol, long delta) {
        reservedShares.merge(symbol, delta, Math::addExact);
        checkInvariants();
    }

    /** Nothing negative, and never more held than owned. Checked with assertions on (tests run with -ea). */
    private void checkInvariants() {
        assert cashCents >= 0 : traderId + " cash went negative: " + cashCents;
        assert reservedCashCents >= 0 && reservedCashCents <= cashCents
                : traderId + " reserved " + reservedCashCents + " of " + cashCents + " cash";
        assert shares.values().stream().allMatch(q -> q >= 0) : traderId + " shares went negative: " + shares;
        assert reservedShares.entrySet().stream().allMatch(e -> e.getValue() >= 0 && e.getValue() <= shares(e.getKey()))
                : traderId + " reserved " + reservedShares + " of " + shares;
    }

    AccountSnapshot snapshot() {
        return new AccountSnapshot(traderId, cashCents, Map.copyOf(shares), reservedCashCents,
                Map.copyOf(reservedShares));
    }
}
