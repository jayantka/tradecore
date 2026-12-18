package com.tradecore.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * Randomized submits and cancels, with the whole book checked by
 * {@link OrderBookInvariantChecker} after every single operation, plus
 * per-trade checks that no order ever trades through its limit and that no
 * shares appear or vanish.
 */
class OrderBookInvariantTest {

    private static final String SYMBOL = "AAPL";

    @Test
    void randomizedFlowKeepsEveryBookInvariant() throws Exception {
        for (long seed = 1; seed <= 20; seed++) {
            runScenario(seed, 2_000);
        }
    }

    private void runScenario(long seed, int steps) throws Exception {
        Random random = new Random(seed);
        AtomicLong tradeIds = new AtomicLong();
        OrderBook<Order> book = new OrderBook<>(SYMBOL, tradeIds::incrementAndGet, () -> 0L);
        Map<Long, Order> orders = new HashMap<>();
        Map<Long, Long> traded = new HashMap<>();
        Map<Long, Long> cancelled = new HashMap<>();
        List<Long> ids = new ArrayList<>();
        long nextId = 1;

        for (int step = 0; step < steps; step++) {
            if (!ids.isEmpty() && random.nextInt(5) == 0) {
                long id = ids.get(random.nextInt(ids.size()));
                book.cancel(id).ifPresent(o -> cancelled.put(id, o.getRemainingQuantity()));
            } else {
                Order order = randomOrder(random, nextId++);
                orders.put(order.getOrderId(), order);
                ids.add(order.getOrderId());
                MatchResult result = book.match(order);
                assertEquals(order.getQuantity(),
                        result.filledQuantity() + result.restingQuantity() + result.cancelledQuantity(),
                        "seed " + seed + ": every share of an order is filled, resting or dropped");
                for (Trade trade : result.trades()) {
                    Order buy = orders.get(trade.buyOrderId());
                    Order sell = orders.get(trade.sellOrderId());
                    assertTrue(buy.canTradeAt(trade.priceCents()), "seed " + seed + ": buy traded through its limit");
                    assertTrue(sell.canTradeAt(trade.priceCents()), "seed " + seed + ": sell traded through its limit");
                    traded.merge(trade.buyOrderId(), trade.quantity(), Long::sum);
                    traded.merge(trade.sellOrderId(), trade.quantity(), Long::sum);
                }
            }
            OrderBookInvariantChecker.check(book);
        }

        // Conservation: for every order, filled shares match its trades, and nothing is lost.
        for (Order order : orders.values()) {
            long fills = traded.getOrDefault(order.getOrderId(), 0L);
            assertEquals(order.getFilledQuantity(), fills, "seed " + seed + ": fills of #" + order.getOrderId());
            long left = order.getRemainingQuantity();
            boolean resting = book.contains(order.getOrderId());
            boolean wasCancelled = cancelled.containsKey(order.getOrderId());
            if (left > 0 && order instanceof LimitOrder) {
                assertTrue(resting ^ wasCancelled,
                        "seed " + seed + ": unfilled limit #" + order.getOrderId() + " is resting or cancelled");
            }
        }
    }

    private static Order randomOrder(Random random, long id) {
        Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
        long quantity = 1 + random.nextInt(50);
        String trader = "t" + random.nextInt(6);
        if (random.nextInt(8) == 0) {
            long protection = random.nextBoolean() ? 0 : 98_00 + random.nextInt(500);
            return new MarketOrder(id, trader, SYMBOL, side, quantity, id, protection);
        }
        long price = 95_00 + random.nextInt(1_000); // $95.00 to $104.99
        return new LimitOrder(id, trader, SYMBOL, side, quantity, price, id);
    }

    @Test
    void protectedMarketBuyStopsAtItsCapAndDropsTheRest() throws Exception {
        OrderBook<Order> book = new OrderBook<>(SYMBOL, new AtomicLong()::incrementAndGet, () -> 0L);
        book.match(new LimitOrder(1, "s", SYMBOL, Side.SELL, 5, 100_00, 1));
        book.match(new LimitOrder(2, "s", SYMBOL, Side.SELL, 5, 110_00, 2));

        MatchResult result = book.match(new MarketOrder(3, "b", SYMBOL, Side.BUY, 8, 3, 105_00));

        assertEquals(5, result.filledQuantity(), "only the $100 level is within $105");
        assertEquals(3, result.cancelledQuantity());
        assertEquals(OrderStatus.CANCELLED, result.status());
        assertEquals(110_00, book.bestAskCents(), "the $110 ask was not touched");
        OrderBookInvariantChecker.check(book);
    }

    @Test
    void protectedMarketSellStopsAtItsFloor() throws Exception {
        OrderBook<Order> book = new OrderBook<>(SYMBOL, new AtomicLong()::incrementAndGet, () -> 0L);
        book.match(new LimitOrder(1, "b", SYMBOL, Side.BUY, 5, 100_00, 1));
        book.match(new LimitOrder(2, "b", SYMBOL, Side.BUY, 5, 90_00, 2));

        MatchResult result = book.match(new MarketOrder(3, "s", SYMBOL, Side.SELL, 8, 3, 95_00));

        assertEquals(5, result.filledQuantity());
        assertEquals(90_00, book.bestBidCents());
    }
}
