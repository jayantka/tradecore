package com.tradecore.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.exception.InvalidOrderException;
import com.tradecore.common.model.BookLevel;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Prices;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OrderBookTest {

    private static final String SYMBOL = "AAPL";
    private static final long NOW = 1_700_000_000_000L;

    private OrderBook<Order> book;
    private long nextOrderId;

    @BeforeEach
    void newBook() {
        AtomicLong tradeIds = new AtomicLong();
        book = new OrderBook<>(SYMBOL, tradeIds::incrementAndGet, () -> NOW);
        nextOrderId = 1;
    }

    // ---- resting and price levels ----

    @Test
    void limitOrderThatDoesNotCrossRestsOnTheBook() throws Exception {
        MatchResult result = book.match(limit("alice", Side.BUY, 100, "99.50"));

        assertEquals(OrderStatus.RESTING, result.status());
        assertEquals(100, result.restingQuantity());
        assertTrue(result.trades().isEmpty());
        assertEquals(9_950, book.bestBidCents());
        assertEquals(0, book.bestAskCents());
        assertEquals(1, book.size());
    }

    @Test
    void snapshotGroupsOrdersByPriceBestFirst() throws Exception {
        book.match(limit("a", Side.BUY, 100, "99.00"));
        book.match(limit("b", Side.BUY, 50, "99.50"));
        book.match(limit("c", Side.BUY, 25, "99.50"));
        book.match(limit("d", Side.SELL, 10, "101.00"));
        book.match(limit("e", Side.SELL, 20, "100.50"));

        BookSnapshot snapshot = book.snapshot(10);

        assertEquals(List.of(new BookLevel(9_950, 75, 2), new BookLevel(9_900, 100, 1)), snapshot.bids());
        assertEquals(List.of(new BookLevel(10_050, 20, 1), new BookLevel(10_100, 10, 1)), snapshot.asks());
        assertEquals(1, book.snapshot(1).bids().size());
    }

    // ---- price-time priority ----

    @Test
    void buyTradesAgainstTheLowestAskFirstAtTheRestingPrice() throws Exception {
        Order cheap = limit("s1", Side.SELL, 10, "100.00");
        Order dear = limit("s2", Side.SELL, 10, "100.50");
        book.match(dear);
        book.match(cheap);

        MatchResult result = book.match(limit("buyer", Side.BUY, 10, "101.00"));

        assertEquals(OrderStatus.FILLED, result.status());
        Trade trade = result.trades().get(0);
        assertEquals(cheap.getOrderId(), trade.sellOrderId());
        assertEquals(10_000, trade.priceCents(), "trades at the resting order's price, not the buyer's limit");
        assertTrue(book.contains(dear.getOrderId()));
    }

    @Test
    void sellTradesAgainstTheHighestBidFirst() throws Exception {
        book.match(limit("b1", Side.BUY, 10, "99.00"));
        Order best = limit("b2", Side.BUY, 10, "99.75");
        book.match(best);

        MatchResult result = book.match(limit("seller", Side.SELL, 10, "98.00"));

        assertEquals(best.getOrderId(), result.trades().get(0).buyOrderId());
        assertEquals(9_975, result.trades().get(0).priceCents());
    }

    @Test
    void ordersAtTheSamePriceFillOldestFirst() throws Exception {
        Order first = limit("early", Side.SELL, 10, "100.00");
        Order second = limit("late", Side.SELL, 10, "100.00");
        book.match(first);
        book.match(second);

        MatchResult result = book.match(limit("buyer", Side.BUY, 10, "100.00"));

        assertEquals(first.getOrderId(), result.trades().get(0).sellOrderId());
        assertFalse(book.contains(first.getOrderId()));
        assertTrue(book.contains(second.getOrderId()));
    }

    @Test
    void restingOrdersAreListedInPriorityOrder() throws Exception {
        Order a = limit("a", Side.SELL, 5, "101.00");
        Order b = limit("b", Side.SELL, 5, "100.00");
        Order c = limit("c", Side.SELL, 5, "100.00");
        book.match(a);
        book.match(b);
        book.match(c);

        assertEquals(List.of(b, c, a), book.restingOrders(Side.SELL));
    }

    @Test
    void limitBuyStopsAtItsLimitPrice() throws Exception {
        book.match(limit("s1", Side.SELL, 10, "100.00"));
        book.match(limit("s2", Side.SELL, 10, "100.25"));

        MatchResult result = book.match(limit("buyer", Side.BUY, 30, "100.10"));

        assertEquals(OrderStatus.PARTIALLY_FILLED, result.status());
        assertEquals(10, result.filledQuantity());
        assertEquals(20, result.restingQuantity());
        assertEquals(10_010, book.bestBidCents());
        assertEquals(10_025, book.bestAskCents());
    }

    // ---- partial fills ----

    @Test
    void largeOrderSweepsSeveralLevelsAndRestsTheRest() throws Exception {
        book.match(limit("s1", Side.SELL, 10, "100.00"));
        book.match(limit("s2", Side.SELL, 20, "100.50"));

        MatchResult result = book.match(limit("buyer", Side.BUY, 50, "101.00"));

        assertEquals(2, result.trades().size());
        assertEquals(30, result.filledQuantity());
        assertEquals(20, result.restingQuantity());
        assertEquals(10_033, result.averagePriceCents()); // (10 x 100.00 + 20 x 100.50) / 30
        assertEquals(10_100, book.bestBidCents());
        assertEquals(0, book.bestAskCents());
    }

    @Test
    void smallOrderLeavesTheRestingOrderPartiallyFilled() throws Exception {
        Order resting = limit("seller", Side.SELL, 100, "100.00");
        book.match(resting);

        book.match(limit("buyer", Side.BUY, 30, "100.00"));

        assertEquals(70, resting.getRemainingQuantity());
        assertEquals(new BookLevel(10_000, 70, 1), book.snapshot(1).asks().get(0));
    }

    // ---- market orders ----

    @Test
    void marketOrderTakesWhateverPriceIsAvailable() throws Exception {
        book.match(limit("s1", Side.SELL, 10, "100.00"));
        book.match(limit("s2", Side.SELL, 10, "250.00"));

        MatchResult result = book.match(market("buyer", Side.BUY, 20));

        assertEquals(OrderStatus.FILLED, result.status());
        assertEquals(25_000, result.trades().get(1).priceCents());
        assertEquals(0, book.size());
    }

    @Test
    void marketOrderNeverRestsAndDropsWhatItCannotFill() throws Exception {
        book.match(limit("s1", Side.SELL, 10, "100.00"));

        MatchResult result = book.match(market("buyer", Side.BUY, 25));

        assertEquals(OrderStatus.CANCELLED, result.status());
        assertEquals(10, result.filledQuantity());
        assertEquals(15, result.cancelledQuantity());
        assertEquals(0, result.restingQuantity());
        assertEquals(0, book.size());
    }

    @Test
    void marketOrderOnAnEmptyBookTradesNothing() throws Exception {
        MatchResult result = book.match(market("seller", Side.SELL, 10));

        assertEquals(OrderStatus.CANCELLED, result.status());
        assertEquals(10, result.cancelledQuantity());
        assertEquals(0, result.averagePriceCents());
    }

    // ---- cancellations ----

    @Test
    void cancelRemovesTheOrderAndItsEmptyLevel() throws Exception {
        Order order = limit("alice", Side.BUY, 10, "99.00");
        book.match(order);

        assertEquals(order, book.cancel(order.getOrderId()).orElseThrow());
        assertEquals(0, book.size());
        assertEquals(0, book.bestBidCents());
        assertTrue(book.snapshot(5).bids().isEmpty());
    }

    @Test
    void cancelledOrderNoLongerTrades() throws Exception {
        Order cancelled = limit("s1", Side.SELL, 10, "100.00");
        Order other = limit("s2", Side.SELL, 10, "100.00");
        book.match(cancelled);
        book.match(other);
        book.cancel(cancelled.getOrderId());

        MatchResult result = book.match(limit("buyer", Side.BUY, 10, "100.00"));

        assertEquals(other.getOrderId(), result.trades().get(0).sellOrderId());
    }

    @Test
    void cancellingAnUnknownOrFilledOrderReturnsEmpty() throws Exception {
        Order sell = limit("s", Side.SELL, 10, "100.00");
        book.match(sell);
        book.match(limit("b", Side.BUY, 10, "100.00"));

        assertTrue(book.cancel(sell.getOrderId()).isEmpty(), "already filled");
        assertTrue(book.cancel(12_345).isEmpty(), "never existed");
    }

    // ---- validation ----

    @Test
    void rejectsOrdersForAnotherSymbol() {
        Order msft = new LimitOrder(nextOrderId++, "a", "MSFT", Side.BUY, 10, 10_000, NOW);
        assertThrows(InvalidOrderException.class, () -> book.match(msft));
    }

    @Test
    void rejectsADuplicateOrderId() throws Exception {
        book.match(new LimitOrder(7, "a", SYMBOL, Side.BUY, 10, 9_900, NOW));
        Order duplicate = new LimitOrder(7, "b", SYMBOL, Side.BUY, 10, 9_800, NOW);

        assertThrows(InvalidOrderException.class, () -> book.match(duplicate));
        assertEquals(1, book.size());
    }

    @Test
    void rejectsAnOrderThatHasAlreadyTraded() {
        Order used = limit("a", Side.BUY, 10, "99.00");
        used.fill(1);
        assertThrows(InvalidOrderException.class, () -> book.match(used));
    }

    // ---- trades, quotes ----

    @Test
    void tradesCarryBothSidesAndUniqueIncreasingIds() throws Exception {
        Order sell = limit("seller", Side.SELL, 5, "100.00");
        book.match(sell);
        book.match(limit("seller", Side.SELL, 5, "100.00"));
        Order buy = limit("buyer", Side.BUY, 10, "100.00");

        List<Trade> trades = book.match(buy).trades();

        Trade first = trades.get(0);
        assertEquals(buy.getOrderId(), first.buyOrderId());
        assertEquals(sell.getOrderId(), first.sellOrderId());
        assertEquals("buyer", first.buyerId());
        assertEquals("seller", first.sellerId());
        assertEquals(NOW, first.timestampMillis());
        assertEquals(1, first.tradeId());
        assertEquals(2, trades.get(1).tradeId());
    }

    @Test
    void quoteReportsTopOfBookLastPriceAndVolume() throws Exception {
        book.match(limit("s", Side.SELL, 10, "100.00"));
        book.match(limit("s", Side.SELL, 10, "100.50"));
        book.match(limit("b", Side.BUY, 4, "100.00"));
        book.match(limit("b", Side.BUY, 10, "99.00"));

        Quote quote = book.quote();

        assertEquals(new Quote(SYMBOL, 9_900, 10_000, 10_000, 4, NOW), quote);
    }

    /**
     * Many random orders: the book must never cross, no order may be overfilled,
     * and every trade must move equal shares from seller to buyer.
     */
    @Test
    void randomOrderFlowKeepsTheBookConsistent() throws Exception {
        Random random = new Random(42);
        Map<Long, Order> orders = new HashMap<>();
        Map<Long, Long> tradedPerOrder = new HashMap<>();
        List<Long> restingIds = new ArrayList<>();

        for (int i = 0; i < 20_000; i++) {
            if (random.nextInt(10) == 0 && !restingIds.isEmpty()) {
                book.cancel(restingIds.remove(random.nextInt(restingIds.size())));
                continue;
            }
            Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
            long quantity = 1 + random.nextInt(100);
            Order order = random.nextInt(5) == 0
                    ? market("t" + random.nextInt(20), side, quantity)
                    : new LimitOrder(nextOrderId++, "t" + random.nextInt(20), SYMBOL, side, quantity,
                            9_900 + random.nextInt(200), NOW);
            orders.put(order.getOrderId(), order);

            MatchResult result = book.match(order);

            assertTrue(book.isUncrossed(), "book crossed at step " + i);
            assertEquals(order.getQuantity(),
                    result.filledQuantity() + result.restingQuantity() + result.cancelledQuantity());
            for (Trade trade : result.trades()) {
                assertEquals(Side.BUY, orders.get(trade.buyOrderId()).getSide());
                assertEquals(Side.SELL, orders.get(trade.sellOrderId()).getSide());
                tradedPerOrder.merge(trade.buyOrderId(), trade.quantity(), Long::sum);
                tradedPerOrder.merge(trade.sellOrderId(), trade.quantity(), Long::sum);
            }
            if (result.restingQuantity() > 0) {
                restingIds.add(order.getOrderId());
            }
        }

        tradedPerOrder.forEach((id, traded) -> {
            Order order = orders.get(id);
            assertEquals(order.getFilledQuantity(), traded.longValue(), "order " + id);
            assertTrue(traded <= order.getQuantity(), "order " + id + " overfilled");
        });
    }

    // ---- helpers ----

    private Order limit(String trader, Side side, long quantity, String price) {
        return new LimitOrder(nextOrderId++, trader, SYMBOL, side, quantity,
                Prices.parse(price), NOW);
    }

    private Order market(String trader, Side side, long quantity) {
        return new MarketOrder(nextOrderId++, trader, SYMBOL, side, quantity, NOW);
    }
}
