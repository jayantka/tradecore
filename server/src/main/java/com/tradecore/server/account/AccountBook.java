package com.tradecore.server.account;

import com.tradecore.common.exception.InsufficientFundsException;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Prices;
import com.tradecore.common.model.Side;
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
 *
 * <p>Accepting an order holds what it could need (cash for a buy, shares for
 * a sell) until it fills or closes. Each fill is paid from its order's hold,
 * so a trade the engine makes can always settle and no balance goes negative.
 */
public final class AccountBook {

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();
    /** What each open order still holds, by order id. Fields change only under the owner's account lock. */
    private final Map<Long, Hold> holds = new ConcurrentHashMap<>();

    /** Cash or shares held for one open order. */
    private static final class Hold {
        final String traderId;
        final String symbol;
        final Side side;
        /** Most the order pays per share: its limit, or the price cap for a market buy. */
        final long maxPriceCents;
        long cashCents;
        long shares;

        Hold(Order order, long maxPriceCents, long cashCents, long shares) {
            this.traderId = order.getTraderId();
            this.symbol = order.getSymbol();
            this.side = order.getSide();
            this.maxPriceCents = maxPriceCents;
            this.cashCents = cashCents;
            this.shares = shares;
        }
    }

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
     * Holds what a new order could need: for a buy, quantity times its limit
     * (or {@code marketBuyCapCents} for a market buy); for a sell, the shares.
     *
     * @throws InsufficientFundsException if the trader's available (not yet
     *         held) cash or shares do not cover it; nothing is held then
     */
    public void reserve(Order order, long marketBuyCapCents) throws InsufficientFundsException {
        Account account = require(order.getTraderId());
        long maxPrice = order instanceof LimitOrder limit ? limit.getLimitPriceCents() : marketBuyCapCents;
        account.lock().lock();
        try {
            if (order.getSide() == Side.BUY) {
                long needed = Math.multiplyExact(order.getQuantity(), maxPrice);
                if (account.availableCashCents() < needed) {
                    throw new InsufficientFundsException("order needs $" + Prices.format(needed) + " but only $"
                            + Prices.format(account.availableCashCents()) + " is available");
                }
                account.reserveCash(needed);
                holds.put(order.getOrderId(), new Hold(order, maxPrice, needed, 0));
            } else {
                long available = account.availableShares(order.getSymbol());
                if (available < order.getQuantity()) {
                    throw new InsufficientFundsException("order sells " + order.getQuantity() + " "
                            + order.getSymbol() + " but only " + available + " are available (no short selling)");
                }
                account.reserveShares(order.getSymbol(), order.getQuantity());
                holds.put(order.getOrderId(), new Hold(order, maxPrice, 0, order.getQuantity()));
            }
        } finally {
            account.lock().unlock();
        }
    }

    /** Returns whatever a closed order still holds to its trader. Safe to call twice. */
    public void release(long orderId) {
        Hold hold = holds.remove(orderId);
        if (hold == null) {
            return;
        }
        Account account = require(hold.traderId);
        account.lock().lock();
        try {
            account.reserveCash(-hold.cashCents);
            account.reserveShares(hold.symbol, -hold.shares);
            hold.cashCents = 0;
            hold.shares = 0;
        } finally {
            account.lock().unlock();
        }
    }

    /** Number of orders currently holding funds. */
    public int openHolds() {
        return holds.size();
    }

    /**
     * Moves cash from buyer to seller and shares from seller to buyer, paying
     * from the two orders' holds. Both accounts are locked for the whole move,
     * so no other thread sees half a trade.
     *
     * @throws InsufficientFundsException if the buyer lacks the cash or the
     *         seller the shares; nothing changes in that case
     */
    public void applyTrade(Trade trade) throws InsufficientFundsException {
        Account buyer = require(trade.buyerId());
        Account seller = require(trade.sellerId());
        long cost = Math.multiplyExact(trade.priceCents(), trade.quantity());
        withBothLocked(buyer, seller, () -> {
            Hold buyHold = holds.get(trade.buyOrderId());
            Hold sellHold = holds.get(trade.sellOrderId());
            // What the orders' holds give back for this fill; the rest of the cost comes from free balance.
            long cashReleased = buyHold == null || !buyHold.traderId.equals(buyer.traderId()) ? 0
                    : Math.min(buyHold.cashCents, Math.multiplyExact(trade.quantity(), buyHold.maxPriceCents));
            long sharesReleased = sellHold == null || !sellHold.traderId.equals(seller.traderId()) ? 0
                    : Math.min(sellHold.shares, trade.quantity());
            if (buyer.availableCashCents() + cashReleased < cost) {
                throw new InsufficientFundsException(buyer.traderId() + " has $"
                        + Prices.format(buyer.availableCashCents() + cashReleased) + " for trade "
                        + trade.tradeId() + " costing $" + Prices.format(cost));
            }
            if (seller.availableShares(trade.symbol()) + sharesReleased < trade.quantity()) {
                throw new InsufficientFundsException(seller.traderId() + " has "
                        + (seller.availableShares(trade.symbol()) + sharesReleased) + " " + trade.symbol()
                        + " for trade " + trade.tradeId() + " selling " + trade.quantity());
            }
            if (cashReleased > 0) {
                buyHold.cashCents -= cashReleased;
                buyer.reserveCash(-cashReleased);
            }
            if (sharesReleased > 0) {
                sellHold.shares -= sharesReleased;
                seller.reserveShares(trade.symbol(), -sharesReleased);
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
