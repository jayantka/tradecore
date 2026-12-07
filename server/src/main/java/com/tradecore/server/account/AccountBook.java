package com.tradecore.server.account;

import com.tradecore.common.exception.InsufficientFundsException;
import com.tradecore.common.model.Trade;
import com.tradecore.server.db.Database;
import com.tradecore.server.db.Holding;
import com.tradecore.server.db.HoldingDao;
import com.tradecore.server.db.TraderDao;
import com.tradecore.server.db.TraderRecord;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * In-memory balances for every trader, loaded from the database at start-up.
 * Several matching threads settle trades at once, so a trade locks both its
 * accounts. The locks are always taken in trader-id order: two trades between
 * the same pair of traders, in opposite directions, can never each hold one
 * lock while waiting for the other, so they cannot deadlock.
 */
public final class AccountBook {

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();

    /** Loads every trader and their holdings. */
    public static AccountBook load(Database database) throws SQLException {
        AccountBook book = new AccountBook();
        TraderDao traders = new TraderDao();
        HoldingDao holdings = new HoldingDao();
        database.read(c -> {
            Map<String, Map<String, Long>> sharesByTrader = new HashMap<>();
            for (Holding h : holdings.findAll(c)) {
                sharesByTrader.computeIfAbsent(h.traderId(), id -> new HashMap<>()).put(h.symbol(), h.quantity());
            }
            for (TraderRecord t : traders.findAll(c)) {
                book.open(t.traderId(), t.cashCents(), sharesByTrader.getOrDefault(t.traderId(), Map.of()));
            }
            return null;
        });
        return book;
    }

    /** Adds a trader's account; fails if one already exists. */
    public void open(String traderId, long cashCents, Map<String, Long> shares) {
        if (accounts.putIfAbsent(traderId, new Account(traderId, cashCents, shares)) != null) {
            throw new IllegalStateException("account already open: " + traderId);
        }
    }

    public boolean exists(String traderId) {
        return accounts.containsKey(traderId);
    }

    public Optional<AccountSnapshot> snapshot(String traderId) {
        Account account = accounts.get(traderId);
        if (account == null) {
            return Optional.empty();
        }
        account.lock().lock();
        try {
            return Optional.of(account.snapshot());
        } finally {
            account.lock().unlock();
        }
    }

    /**
     * Moves cash from buyer to seller and shares from seller to buyer. Both
     * accounts are locked for the whole move, so no other thread sees half a trade.
     *
     * @throws InsufficientFundsException if the buyer lacks the cash or the
     *         seller the shares; nothing changes in that case
     */
    public void applyTrade(Trade trade) throws InsufficientFundsException {
        Account buyer = require(trade.buyerId());
        Account seller = require(trade.sellerId());
        long cost = Math.multiplyExact(trade.priceCents(), trade.quantity());
        withBothLocked(buyer, seller, () -> {
            if (buyer.cashCents() < cost) {
                throw new InsufficientFundsException(buyer.traderId() + " has " + buyer.cashCents()
                        + " cents, trade " + trade.tradeId() + " costs " + cost);
            }
            if (seller.shares(trade.symbol()) < trade.quantity()) {
                throw new InsufficientFundsException(seller.traderId() + " has " + seller.shares(trade.symbol())
                        + " " + trade.symbol() + ", trade " + trade.tradeId() + " sells " + trade.quantity());
            }
            buyer.addCash(-cost);
            seller.addCash(cost);
            buyer.addShares(trade.symbol(), trade.quantity());
            seller.addShares(trade.symbol(), -trade.quantity());
        });
    }

    /** Work done while holding two account locks; may reject with a checked exception. */
    @FunctionalInterface
    interface LockedWork {
        void run() throws InsufficientFundsException;
    }

    /** Locks both accounts in trader-id order (once if they are the same), runs the work, unlocks. */
    static void withBothLocked(Account a, Account b, LockedWork work) throws InsufficientFundsException {
        Account first = a.traderId().compareTo(b.traderId()) <= 0 ? a : b;
        Account second = first == a ? b : a;
        ReentrantLock firstLock = first.lock();
        ReentrantLock secondLock = second.lock();
        firstLock.lock();
        try {
            secondLock.lock();
            try {
                work.run();
            } finally {
                secondLock.unlock();
            }
        } finally {
            firstLock.unlock();
        }
    }

    Account require(String traderId) {
        Account account = accounts.get(traderId);
        if (account == null) {
            throw new IllegalArgumentException("no account for " + traderId);
        }
        return account;
    }
}
