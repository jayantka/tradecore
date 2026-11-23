package com.tradecore.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import org.junit.jupiter.api.Test;

class OrderTest {

    @Test
    void buyLimitTradesAtOrBelowItsPrice() {
        Order buy = new LimitOrder(1, "alice", "AAPL", Side.BUY, 10, 10_000, 0);
        assertTrue(buy.canTradeAt(9_999));
        assertTrue(buy.canTradeAt(10_000));
        assertFalse(buy.canTradeAt(10_001));
    }

    @Test
    void sellLimitTradesAtOrAboveItsPrice() {
        Order sell = new LimitOrder(2, "bob", "AAPL", Side.SELL, 10, 10_000, 0);
        assertFalse(sell.canTradeAt(9_999));
        assertTrue(sell.canTradeAt(10_001));
    }

    @Test
    void partialFillsTrackRemainingQuantity() {
        Order order = new MarketOrder(3, "alice", "AAPL", Side.BUY, 10, 0);
        order.fill(4);
        assertEquals(6, order.getRemainingQuantity());
        assertThrows(IllegalArgumentException.class, () -> order.fill(7));
        order.fill(6);
        assertTrue(order.isFilled());
    }

    @Test
    void rejectsNonPositiveQuantity() {
        assertThrows(IllegalArgumentException.class, () -> new MarketOrder(4, "a", "AAPL", Side.SELL, 0, 0));
    }

    @Test
    void survivesObjectStreamRoundTrip() throws Exception {
        LimitOrder original = new LimitOrder(5, "alice", "MSFT", Side.SELL, 25, 42_050, 123);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(original);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            LimitOrder copy = (LimitOrder) in.readObject();
            assertEquals(42_050, copy.getLimitPriceCents());
            assertEquals("MSFT", copy.getSymbol());
            assertEquals(25, copy.getRemainingQuantity());
        }
    }

    @Test
    void pricesConvertBetweenDollarsAndCents() {
        assertEquals(10_125, Prices.parse("101.25"));
        assertEquals(500, Prices.parse("5"));
        assertEquals("101.25", Prices.format(10_125));
        assertThrows(ArithmeticException.class, () -> Prices.parse("1.005"));
    }
}
