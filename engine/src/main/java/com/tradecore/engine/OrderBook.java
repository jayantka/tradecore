package com.tradecore.engine;

import com.tradecore.common.exception.InvalidOrderException;
import com.tradecore.common.model.BookLevel;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * One symbol's order book with price-time priority matching.
 *
 * <p>Each side is a {@code TreeMap} from price (in cents) to a FIFO queue of the
 * orders resting at that price:
 * <ul>
 *   <li><b>Price priority</b> comes from the map's {@code Comparator}: bids are
 *       sorted highest first ({@link Comparator#reverseOrder()}), asks lowest
 *       first, so {@code firstEntry()} is always the best price.</li>
 *   <li><b>Time priority</b> comes from the {@code ArrayDeque}: new orders join
 *       the back of their price level and the front one trades first.</li>
 * </ul>
 * An incoming order trades at the <em>resting</em> order's price.
 *
 * <p><b>Not thread-safe by design.</b> Each book is owned by exactly one
 * matching thread ({@link SymbolMatcher}), so it needs no locks.
 *
 * @param <T> the order type this book holds
 */
public class OrderBook<T extends Order> {

    private final String symbol;
    private final NavigableMap<Long, ArrayDeque<T>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final NavigableMap<Long, ArrayDeque<T>> asks = new TreeMap<>();
    /** Every order resting on the book, by id, so cancels do not scan the book. */
    private final Map<Long, T> resting = new HashMap<>();
    private final LongSupplier tradeIds;
    private final LongSupplier clock;

    private long lastPriceCents;
    private long volume;

    /**
     * @param tradeIds hands out unique trade ids (shared across symbols)
     * @param clock    current time in epoch milliseconds, swappable in tests
     */
    public OrderBook(String symbol, LongSupplier tradeIds, LongSupplier clock) {
        if (symbol == null || symbol.isBlank()) {
            throw new IllegalArgumentException("symbol is required");
        }
        this.symbol = symbol;
        this.tradeIds = tradeIds;
        this.clock = clock;
    }

    /**
     * Matches an incoming order against the opposite side of the book.
     * Whatever a limit order cannot fill rests on the book; whatever a market
     * order cannot fill is dropped.
     *
     * @throws InvalidOrderException if the order is for another symbol, has
     *         already traded, or reuses the id of an order on the book
     */
    public MatchResult match(T incoming) throws InvalidOrderException {
        validate(incoming);

        NavigableMap<Long, ArrayDeque<T>> opposite = incoming.getSide() == Side.BUY ? asks : bids;
        List<Trade> trades = new ArrayList<>();

        while (!incoming.isFilled() && !opposite.isEmpty()) {
            Map.Entry<Long, ArrayDeque<T>> best = opposite.firstEntry();
            long price = best.getKey();
            if (!incoming.canTradeAt(price)) {
                break; // the best opposite price is outside the incoming limit
            }
            ArrayDeque<T> level = best.getValue();
            T head = level.peekFirst();
            long quantity = Math.min(incoming.getRemainingQuantity(), head.getRemainingQuantity());

            incoming.fill(quantity);
            head.fill(quantity);
            trades.add(newTrade(incoming, head, price, quantity));
            lastPriceCents = price;
            volume += quantity;

            if (head.isFilled()) {
                level.pollFirst();
                resting.remove(head.getOrderId());
                if (level.isEmpty()) {
                    opposite.pollFirstEntry();
                }
            }
        }

        MatchResult result = finish(incoming, trades);
        assert isUncrossed() : "book crossed after " + incoming + ": bid " + bestBidCents() + " ask " + bestAskCents();
        return result;
    }

    /**
     * Removes a resting order from the book.
     *
     * @return the removed order (no longer touched by the engine), or empty if
     *         no order with that id is resting, for example because it filled
     */
    public Optional<T> cancel(long orderId) {
        T order = resting.remove(orderId);
        if (order == null) {
            return Optional.empty();
        }
        NavigableMap<Long, ArrayDeque<T>> side = sideOf(order.getSide());
        long price = limitPrice(order);
        ArrayDeque<T> level = side.get(price);
        level.remove(order);
        if (level.isEmpty()) {
            side.remove(price);
        }
        return Optional.of(order);
    }

    // ---- queries ----

    public String symbol() {
        return symbol;
    }

    /** Highest bid in cents, or 0 if there are no bids. */
    public long bestBidCents() {
        return bids.isEmpty() ? 0 : bids.firstKey();
    }

    /** Lowest ask in cents, or 0 if there are no asks. */
    public long bestAskCents() {
        return asks.isEmpty() ? 0 : asks.firstKey();
    }

    public long lastPriceCents() {
        return lastPriceCents;
    }

    /** Shares traded since the book was created. */
    public long volume() {
        return volume;
    }

    /** Number of orders resting on the book. */
    public int size() {
        return resting.size();
    }

    public boolean contains(long orderId) {
        return resting.containsKey(orderId);
    }

    /** Resting orders on one side, best price first and oldest first within a price. */
    public List<T> restingOrders(Side side) {
        List<T> orders = new ArrayList<>();
        sideOf(side).values().forEach(orders::addAll);
        return Collections.unmodifiableList(orders);
    }

    /** True if the best bid is below the best ask (or a side is empty). */
    public boolean isUncrossed() {
        return bids.isEmpty() || asks.isEmpty() || bids.firstKey() < asks.firstKey();
    }

    /** Top-of-book quote stamped with the current time. */
    public Quote quote() {
        return new Quote(symbol, bestBidCents(), bestAskCents(), lastPriceCents, volume, clock.getAsLong());
    }

    /** The best {@code depth} price levels of each side. */
    public BookSnapshot snapshot(int depth) {
        return new BookSnapshot(symbol, levels(bids, depth), levels(asks, depth), clock.getAsLong());
    }

    // ---- internals ----

    private void validate(T order) throws InvalidOrderException {
        if (!symbol.equals(order.getSymbol())) {
            throw new InvalidOrderException("order " + order.getOrderId() + " is for " + order.getSymbol()
                    + ", not " + symbol);
        }
        if (order.getFilledQuantity() != 0) {
            throw new InvalidOrderException("order " + order.getOrderId() + " has already traded");
        }
        if (resting.containsKey(order.getOrderId())) {
            throw new InvalidOrderException("order id " + order.getOrderId() + " is already on the book");
        }
    }

    /** Rests or drops what is left of the incoming order and builds its result. */
    private MatchResult finish(T order, List<Trade> trades) {
        long filled = order.getFilledQuantity();
        long left = order.getRemainingQuantity();
        long restingQty = 0;
        long cancelledQty = 0;
        OrderStatus status;

        if (left == 0) {
            status = OrderStatus.FILLED;
        } else if (order instanceof LimitOrder limit) {
            sideOf(order.getSide())
                    .computeIfAbsent(limit.getLimitPriceCents(), price -> new ArrayDeque<>())
                    .addLast(order);
            resting.put(order.getOrderId(), order);
            restingQty = left;
            status = filled == 0 ? OrderStatus.RESTING : OrderStatus.PARTIALLY_FILLED;
        } else {
            cancelledQty = left; // market orders never rest
            status = OrderStatus.CANCELLED;
        }
        return new MatchResult(order.getOrderId(), order.getTraderId(), symbol, order.getSide(), status,
                filled, restingQty, cancelledQty, trades);
    }

    private Trade newTrade(T incoming, T resting, long price, long quantity) {
        T buy = incoming.getSide() == Side.BUY ? incoming : resting;
        T sell = incoming.getSide() == Side.BUY ? resting : incoming;
        return new Trade(tradeIds.getAsLong(), symbol, buy.getOrderId(), sell.getOrderId(),
                buy.getTraderId(), sell.getTraderId(), price, quantity, clock.getAsLong());
    }

    private NavigableMap<Long, ArrayDeque<T>> sideOf(Side side) {
        return side == Side.BUY ? bids : asks;
    }

    /** Only limit orders rest, so every resting order has a limit price. */
    private static long limitPrice(Order order) {
        return ((LimitOrder) order).getLimitPriceCents();
    }

    private static <T extends Order> List<BookLevel> levels(NavigableMap<Long, ArrayDeque<T>> side, int depth) {
        List<BookLevel> levels = new ArrayList<>(Math.min(depth, side.size()));
        for (Map.Entry<Long, ArrayDeque<T>> entry : side.entrySet()) {
            if (levels.size() == depth) {
                break;
            }
            long quantity = entry.getValue().stream().mapToLong(Order::getRemainingQuantity).sum();
            levels.add(new BookLevel(entry.getKey(), quantity, entry.getValue().size()));
        }
        return levels;
    }
}
