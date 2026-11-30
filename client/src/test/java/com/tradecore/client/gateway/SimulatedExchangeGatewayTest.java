package com.tradecore.client.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.OrderAck;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SimulatedExchangeGatewayTest {

    private SimulatedExchangeGateway gateway;
    private final BlockingQueue<OrderAck> acks = new LinkedBlockingQueue<>();
    private final BlockingQueue<Trade> myTrades = new LinkedBlockingQueue<>();

    @BeforeEach
    void connect() {
        gateway = new SimulatedExchangeGateway(Map.of("TEST", 10_000L), 42, 10);
        gateway.addOrderAckListener(acks::add);
        gateway.addTradeListener(trade -> {
            if ("me".equals(trade.buyerId()) || "me".equals(trade.sellerId())) {
                myTrades.add(trade);
            }
        });
        gateway.connect("me", new char[0]);
    }

    @AfterEach
    void close() {
        gateway.close();
    }

    @Test
    void marketOrderIsAckedThenFilledInFull() throws InterruptedException {
        long id = gateway.placeMarketOrder("TEST", Side.BUY, 50);
        OrderAck ack = acks.poll(2, TimeUnit.SECONDS);
        assertEquals(id, ack.orderId());
        assertTrue(ack.accepted());
        Trade fill = myTrades.poll(2, TimeUnit.SECONDS);
        assertEquals(id, fill.buyOrderId());
        assertEquals(50, fill.quantity());
    }

    @Test
    void farLimitOrderRestsAndCanBeCancelled() throws InterruptedException {
        long id = gateway.placeLimitOrder("TEST", Side.BUY, 10, 1);
        assertTrue(acks.poll(2, TimeUnit.SECONDS).accepted());
        gateway.cancelOrder("TEST", id);
        OrderAck cancel = acks.poll(2, TimeUnit.SECONDS);
        assertEquals(id, cancel.orderId());
        assertTrue(cancel.accepted());
        assertTrue(myTrades.isEmpty());
    }

    @Test
    void rejectsUnknownSymbolAndBadQuantity() throws InterruptedException {
        gateway.placeMarketOrder("NOPE", Side.BUY, 10);
        gateway.placeMarketOrder("TEST", Side.SELL, 0);
        List<OrderAck> two = List.of(acks.poll(2, TimeUnit.SECONDS), acks.poll(2, TimeUnit.SECONDS));
        two.forEach(ack -> assertFalse(ack.accepted()));
    }
}
