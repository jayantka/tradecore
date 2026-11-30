package com.tradecore.client.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.OrderAck;
import org.junit.jupiter.api.Test;

class MyOrdersTest {

    private final MyOrders orders = new MyOrders();

    @Test
    void partialThenFullFillRemovesOrder() {
        orders.placed(7, "AAPL", Side.BUY, false, 100, 10_000);
        orders.onAck(new OrderAck(7, true, "accepted"));
        orders.onTrade(new Trade(1, "AAPL", 7, 0, "me", "x", 10_000, 40, 0), "me");
        assertEquals(60, orders.rows().get(0).remaining());
        orders.onTrade(new Trade(2, "AAPL", 7, 0, "me", "x", 10_000, 60, 0), "me");
        assertTrue(orders.rows().isEmpty());
    }

    @Test
    void ignoresOtherTradersFills() {
        orders.placed(7, "AAPL", Side.SELL, false, 100, 10_000);
        assertEquals(null, orders.onTrade(new Trade(1, "AAPL", 3, 7, "a", "b", 10_000, 40, 0), "me"));
        assertEquals(0, orders.rows().get(0).filled());
    }

    @Test
    void rejectionRemovesOrder() {
        orders.placed(7, "AAPL", Side.BUY, true, 100, 0);
        String message = orders.onAck(new OrderAck(7, false, "insufficient funds"));
        assertTrue(message.contains("insufficient funds"));
        assertTrue(orders.rows().isEmpty());
    }

    @Test
    void cancelOnlyAppliesToOpenOrders() {
        orders.placed(7, "AAPL", Side.BUY, false, 100, 10_000);
        assertFalse(orders.cancelRequested(7));
        orders.onAck(new OrderAck(7, true, "accepted"));
        assertTrue(orders.cancelRequested(7));
        orders.onAck(new OrderAck(7, true, "cancelled"));
        assertTrue(orders.rows().isEmpty());
    }
}
