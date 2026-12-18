package com.tradecore.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.bots.live.BotRunner;
import com.tradecore.bots.live.BotStats;
import com.tradecore.common.gateway.SocketExchangeGateway;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.OrderAck;
import com.tradecore.server.engine.EngineAdapter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** The client connector against the real server and engine, including Jayant's demo bots. */
@Timeout(60)
class SocketGatewayTest {

    private static final char[] PASSWORD = "secret-pw".toCharArray();

    @TempDir
    Path dir;

    private ExchangeServer server;

    @BeforeEach
    void start() throws Exception {
        ExchangeConfig d = ExchangeConfig.defaults();
        server = ExchangeServer.start(new ExchangeConfig(0, dir.resolve("gw.db"), d.referencePricesCents(),
                d.startingCashCents(), d.startingShares()), EngineAdapter::new);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void connectsAndReceivesSymbolsBalancesAndQuotes() throws Exception {
        try (SocketExchangeGateway gateway = new SocketExchangeGateway("localhost", server.port())) {
            BlockingQueue<Quote> quotes = new LinkedBlockingQueue<>();
            gateway.addQuoteListener(quotes::add);
            assertEquals("alice", gateway.connect("alice", PASSWORD));
            assertEquals(List.of("AAPL", "MSFT", "NVDA", "TSLA"), gateway.symbols());
            assertEquals(100_000_00, gateway.login().cashCents());
            assertTrue(gateway.isConnected());

            Quote quote = quotes.poll(5, TimeUnit.SECONDS);
            assertTrue(quote != null && quote.lastPriceCents() > 0, "reference price before any trade: " + quote);
        }
    }

    @Test
    void wrongPasswordIsAnIOExceptionWithTheReason() throws Exception {
        new SocketExchangeGateway("localhost", server.port()).connect("alice", PASSWORD);
        try (SocketExchangeGateway gateway = new SocketExchangeGateway("localhost", server.port())) {
            IOException refused = assertThrows(IOException.class, () -> gateway.connect("alice", "nope!".toCharArray()));
            assertTrue(refused.getMessage().contains("Wrong password for alice"), refused.getMessage());
            assertFalse(gateway.isConnected());
        }
    }

    @Test
    void aRefusedServerKeyStopsTheLoginBeforeThePasswordIsSent() throws Exception {
        try (SocketExchangeGateway gateway = new SocketExchangeGateway("localhost", server.port())) {
            java.util.concurrent.atomic.AtomicReference<byte[]> seen = new java.util.concurrent.atomic.AtomicReference<>();
            gateway.setServerVerifier((host, port, key) -> {
                seen.set(key);
                throw new IOException("not the exchange I know");
            });
            IOException refused = assertThrows(IOException.class, () -> gateway.connect("alice", PASSWORD));
            assertEquals("not the exchange I know", refused.getMessage());
            assertTrue(seen.get() != null && seen.get().length > 200, "the verifier saw the server's RSA key");
            assertFalse(gateway.isConnected());
        }
    }

    @Test
    void ordersPlacedThroughTwoGatewaysTradeAndCancelsWork() throws Exception {
        try (SocketExchangeGateway alice = new SocketExchangeGateway("localhost", server.port());
             SocketExchangeGateway bob = new SocketExchangeGateway("localhost", server.port())) {
            BlockingQueue<OrderAck> aliceAcks = new LinkedBlockingQueue<>();
            BlockingQueue<OrderAck> bobAcks = new LinkedBlockingQueue<>();
            BlockingQueue<Trade> bobTrades = new LinkedBlockingQueue<>();
            alice.addOrderAckListener(aliceAcks::add);
            bob.addOrderAckListener(bobAcks::add);
            bob.addTradeListener(bobTrades::add);
            alice.connect("alice", PASSWORD);
            bob.connect("bob", PASSWORD);

            long sell = alice.placeLimitOrder("AAPL", Side.SELL, 10, 235_00);
            assertAck(aliceAcks, sell, true);
            long buy = bob.placeMarketOrder("AAPL", Side.BUY, 4);
            assertAck(bobAcks, buy, true);
            Trade trade = bobTrades.poll(5, TimeUnit.SECONDS);
            assertEquals(4, trade.quantity());
            assertEquals(sell, trade.sellOrderId());
            assertEquals(buy, trade.buyOrderId());
            assertNotEquals(sell, buy);

            alice.cancelOrder("AAPL", sell);
            OrderAck cancelled = assertAck(aliceAcks, sell, true);
            assertEquals("cancelled", cancelled.reason());

            long bad = alice.placeLimitOrder("AAPL", Side.BUY, 0, 235_00); // refused locally, before sending
            assertAck(aliceAcks, bad, false);
        }
    }

    @Test
    void demoBotsTradeOnTheRealExchange() throws Exception {
        // Start the bots well after the server, on a book that has been quiet for longer than the
        // 2 s the bots allow for a quote's age: quotes must still look fresh to them.
        Thread.sleep(3_000);
        int port = server.port();
        BotRunner bots = BotRunner.demoFleet(
                () -> new SocketExchangeGateway("localhost", port, "bot-password".toCharArray()));
        bots.startAll();
        try {
            long deadline = System.currentTimeMillis() + 40_000;
            long trades = 0;
            while (trades == 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(500);
                trades = bots.leaderboard().stream().mapToLong(BotStats::trades).sum();
            }
            assertTrue(trades > 0, "bots traded on the exchange: " + bots.leaderboard());
        } finally {
            bots.stopAll();
        }
    }

    private static OrderAck assertAck(BlockingQueue<OrderAck> acks, long orderId, boolean accepted)
            throws InterruptedException {
        OrderAck ack = acks.poll(5, TimeUnit.SECONDS);
        assertTrue(ack != null, "no ack for " + orderId);
        assertEquals(orderId, ack.orderId());
        assertEquals(accepted, ack.accepted(), ack.reason());
        return ack;
    }
}
