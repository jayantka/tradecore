package com.tradecore.client.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.gateway.ExchangeGateway;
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

class SimulatedMarketTest {

    private SimulatedMarket market;
    private ExchangeGateway me;
    private final BlockingQueue<OrderAck> acks = new LinkedBlockingQueue<>();
    private final BlockingQueue<Trade> myTrades = new LinkedBlockingQueue<>();

    @BeforeEach
    void connect() throws Exception {
        market = new SimulatedMarket(Map.of("TEST", 10_000L), 42, 10);
        me = market.newSession();
        me.addOrderAckListener(acks::add);
        me.addTradeListener(trade -> {
            if ("me".equals(trade.buyerId()) || "me".equals(trade.sellerId())) {
                myTrades.add(trade);
            }
        });
        me.connect("me", new char[0]);
    }

    @AfterEach
    void close() {
        market.shutdown();
    }

    @Test
    void marketOrderIsAckedThenFilledInFull() throws Exception {
        long id = me.placeMarketOrder("TEST", Side.BUY, 50);
        OrderAck ack = acks.poll(2, TimeUnit.SECONDS);
        assertEquals(id, ack.orderId());
        assertTrue(ack.accepted());
        Trade fill = myTrades.poll(2, TimeUnit.SECONDS);
        assertEquals(id, fill.buyOrderId());
        assertEquals(50, fill.quantity());
    }

    @Test
    void farLimitOrderRestsAndCanBeCancelled() throws Exception {
        long id = me.placeLimitOrder("TEST", Side.BUY, 10, 1);
        assertTrue(acks.poll(2, TimeUnit.SECONDS).accepted());
        me.cancelOrder("TEST", id);
        OrderAck cancel = acks.poll(2, TimeUnit.SECONDS);
        assertEquals(id, cancel.orderId());
        assertTrue(cancel.accepted());
        assertTrue(myTrades.isEmpty());
    }

    @Test
    void rejectsUnknownSymbolAndBadQuantity() throws Exception {
        me.placeMarketOrder("NOPE", Side.BUY, 10);
        me.placeMarketOrder("TEST", Side.SELL, 0);
        List<OrderAck> two = List.of(acks.poll(2, TimeUnit.SECONDS), acks.poll(2, TimeUnit.SECONDS));
        two.forEach(ack -> assertFalse(ack.accepted()));
    }

    @Test
    void sessionsSeeEachOthersTradesButOnlyTheirOwnAcks() throws Exception {
        ExchangeGateway bot = market.newSession();
        BlockingQueue<OrderAck> botAcks = new LinkedBlockingQueue<>();
        bot.addOrderAckListener(botAcks::add);
        bot.connect("bot", new char[0]);

        BlockingQueue<Trade> seenByMe = new LinkedBlockingQueue<>();
        me.addTradeListener(trade -> {
            if ("bot".equals(trade.sellerId())) {
                seenByMe.add(trade);
            }
        });
        long id = bot.placeMarketOrder("TEST", Side.SELL, 30);
        assertEquals(id, botAcks.poll(2, TimeUnit.SECONDS).orderId());
        assertEquals(30, seenByMe.poll(2, TimeUnit.SECONDS).quantity());
        assertTrue(acks.isEmpty());
    }

    @Test
    void cannotCancelAnotherTradersOrder() throws Exception {
        long id = me.placeLimitOrder("TEST", Side.BUY, 10, 1);
        assertTrue(acks.poll(2, TimeUnit.SECONDS).accepted());
        ExchangeGateway other = market.newSession();
        BlockingQueue<OrderAck> otherAcks = new LinkedBlockingQueue<>();
        other.addOrderAckListener(otherAcks::add);
        other.connect("other", new char[0]);
        other.cancelOrder("TEST", id);
        assertFalse(otherAcks.poll(2, TimeUnit.SECONDS).accepted());
    }
}
