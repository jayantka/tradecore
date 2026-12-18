package com.tradecore.engine;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Side;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Inspects a whole {@link OrderBook} and fails loudly if any rule of a
 * price-time priority book is broken. Used after every step of randomized
 * tests, so a bug shows up at the operation that caused it.
 *
 * <p>Rules checked:
 * <ul>
 *   <li>the book is not crossed (best bid below best ask);</li>
 *   <li>every resting order is a limit order with shares left, on the right side;</li>
 *   <li>no order id rests twice, and {@link OrderBook#size()} matches what rests;</li>
 *   <li>within a side, prices are in priority order (bids high to low, asks low to high);</li>
 *   <li>within one price, orders are in arrival order (FIFO), given ids that increase with arrival;</li>
 *   <li>no order has filled more than its quantity.</li>
 * </ul>
 */
final class OrderBookInvariantChecker {

    private OrderBookInvariantChecker() {
    }

    static void check(OrderBook<? extends Order> book) {
        if (!book.isUncrossed()) {
            fail("book crossed: bid " + book.bestBidCents() + " >= ask " + book.bestAskCents());
        }
        Set<Long> seen = new HashSet<>();
        int count = 0;
        for (Side side : Side.values()) {
            List<? extends Order> orders = book.restingOrders(side);
            long previousPrice = -1;
            long previousIdAtPrice = -1;
            for (Order order : orders) {
                count++;
                if (!(order instanceof LimitOrder limit)) {
                    fail("a market order is resting: " + order);
                    return;
                }
                if (order.getSide() != side) {
                    fail(order + " rests on the " + side + " side");
                }
                if (order.getRemainingQuantity() <= 0 || order.isFilled()) {
                    fail("filled order still on the book: " + order);
                }
                if (order.getFilledQuantity() < 0 || order.getFilledQuantity() > order.getQuantity()) {
                    fail("bad filled quantity " + order.getFilledQuantity() + " on " + order);
                }
                if (!seen.add(order.getOrderId())) {
                    fail("order id rests twice: " + order.getOrderId());
                }
                if (!book.contains(order.getOrderId())) {
                    fail("order on a price level but missing from the id index: " + order);
                }
                long price = limit.getLimitPriceCents();
                if (previousPrice != -1) {
                    boolean worse = side == Side.BUY ? price > previousPrice : price < previousPrice;
                    if (worse) {
                        fail(side + " levels out of priority order: " + previousPrice + " then " + price);
                    }
                    if (price == previousPrice && order.getOrderId() < previousIdAtPrice) {
                        fail("FIFO broken at " + price + ": #" + previousIdAtPrice + " ahead of #" + order.getOrderId());
                    }
                }
                previousPrice = price;
                previousIdAtPrice = order.getOrderId();
            }
        }
        if (count != book.size()) {
            fail("size() says " + book.size() + " but " + count + " orders rest");
        }
    }

    private static void fail(String message) {
        throw new AssertionError(message);
    }
}
