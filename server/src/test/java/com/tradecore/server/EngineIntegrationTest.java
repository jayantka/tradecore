package com.tradecore.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.CancelOrderRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.OrderAck;
import com.tradecore.common.protocol.QuoteEvent;
import com.tradecore.common.protocol.TradeEvent;
import com.tradecore.server.db.Database;
import com.tradecore.server.db.OrderDao;
import com.tradecore.server.db.OrderRecord;
import com.tradecore.server.db.TradeDao;
import com.tradecore.server.engine.EngineAdapter;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The whole exchange with the real matching engine: signed orders over sockets
 * are matched, settled in SQLite and broadcast. AAPL's reference price is $234.50.
 */
@Timeout(30)
class EngineIntegrationTest {

    private static final long START_CASH = 10_000_00; // $10,000
    private static final long START_SHARES = 100;

    @TempDir
    Path dir;

    private ExchangeServer server;

    @BeforeEach
    void start() throws Exception {
        ExchangeConfig defaults = ExchangeConfig.defaults();
        server = ExchangeServer.start(new ExchangeConfig(0, dir.resolve("live.db"), defaults.referencePricesCents(),
                START_CASH, START_SHARES), EngineAdapter::new);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void crossingOrdersTradeAtTheRestingPriceSettleAndReleaseTheRestOfTheHold() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            alice.place(new LimitOrder(11, "alice", "AAPL", Side.SELL, 10, 235_00, 1));
            assertTrue(alice.next(OrderAck.class).accepted());
            bob.place(new LimitOrder(21, "bob", "AAPL", Side.BUY, 10, 236_00, 2)); // holds $2,360
            assertTrue(bob.next(OrderAck.class).accepted());

            Trade trade = alice.next(TradeEvent.class).trade();
            assertEquals(trade, bob.next(TradeEvent.class).trade());
            assertEquals(235_00, trade.priceCents(), "price-time priority: resting order's price");
            assertEquals(10, trade.quantity());
            assertEquals(11, trade.sellOrderId());
            assertEquals(21, trade.buyOrderId());

            // Bob paid $2,350, and the $10 of his hold the better price saved is free again: $7,650 available.
            bob.place(new LimitOrder(22, "bob", "AAPL", Side.BUY, 33, 235_00, 3)); // $7,755
            assertFalse(bob.next(OrderAck.class).accepted());
            bob.place(new LimitOrder(23, "bob", "AAPL", Side.BUY, 32, 235_00, 4)); // $7,520
            assertTrue(bob.next(OrderAck.class).accepted());
        }
        server.close();
        Database db = Database.open(dir.resolve("live.db"));
        assertEquals(OrderRecord.Status.FILLED, db.read(c -> new OrderDao().findById(c, 11L)).orElseThrow().status());
        assertEquals(OrderRecord.Status.FILLED, db.read(c -> new OrderDao().findById(c, 21L)).orElseThrow().status());
        start();
        try (TestClient alice = new TestClient(server.port())) {
            LoginResponse balances = alice.login("alice", TestClient.PASSWORD);
            assertEquals(START_CASH + 2_350_00, balances.cashCents());
            assertEquals(START_SHARES - 10, balances.shares().get("AAPL"));
        }
    }

    /**
     * The professor's feedback: no thread per symbol and no platform thread per
     * client. Twenty connected clients add no operating system threads, and the
     * operator's status shows the shared matching pool.
     */
    @Test
    void clientsAndSymbolsDoNotEachGetAnOperatingSystemThread() throws Exception {
        server.close();
        ExchangeConfig defaults = ExchangeConfig.defaults();
        ExchangeConfig config = new ExchangeConfig(0, dir.resolve("pool.db"), defaults.referencePricesCents(),
                START_CASH, START_SHARES, 2);
        server = ExchangeServer.start(config, (listener, symbols, nextTradeId) ->
                new EngineAdapter(listener, symbols, nextTradeId, config.matcherThreads()));

        java.util.List<TestClient> clients = new java.util.ArrayList<>();
        try {
            for (int i = 0; i < 20; i++) {
                clients.add(TestClient.loggedIn(server.port(), "t" + i));
            }
            clients.get(0).place(new LimitOrder(61, "t0", "AAPL", Side.SELL, 1, 235_00, 1));
            assertTrue(clients.get(0).next(OrderAck.class).accepted());
            clients.get(1).place(new LimitOrder(62, "t1", "AAPL", Side.BUY, 1, 235_00, 2));
            assertTrue(clients.get(1).next(OrderAck.class).accepted());
            clients.get(1).next(TradeEvent.class);

            // getAllStackTraces lists platform threads only; virtual threads are not in it.
            java.util.Set<String> names = Thread.getAllStackTraces().keySet().stream().map(Thread::getName)
                    .collect(java.util.stream.Collectors.toSet());
            assertTrue(names.stream().noneMatch(n -> n.startsWith("client-")), "client threads are virtual");
            assertTrue(names.stream().noneMatch(n -> n.startsWith("matcher-AAPL")), "no per-symbol thread");

            String status = server.status();
            assertTrue(status.contains("matching: 2 shared threads for 4 symbols"), status);
            assertTrue(status.contains("busiest: AAPL 2"), status);
            assertTrue(status.contains("clients: 20 signed in"), status);
        } finally {
            for (TestClient client : clients) {
                client.close();
            }
        }
    }

    @Test
    void marketOrderWithNoLiquidityExpiresAndReleasesItsHold() throws Exception {
        try (TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            bob.place(new MarketOrder(31, "bob", "MSFT", Side.BUY, 10, 1));
            assertTrue(bob.next(OrderAck.class).accepted());
            OrderAck expired = bob.next(OrderAck.class);
            assertEquals(31, expired.orderId());
            assertFalse(expired.accepted());
            assertTrue(expired.reason().contains("no liquidity"), expired.reason());

            bob.place(new LimitOrder(32, "bob", "AAPL", Side.BUY, 42, 234_00, 2)); // $9,828: needs the hold back
            assertTrue(bob.next(OrderAck.class).accepted());
        }
    }

    @Test
    void partFilledOrderCanBeCancelledAndOnlyItsRestIsReleased() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            alice.place(new LimitOrder(41, "alice", "AAPL", Side.SELL, 10, 235_00, 1));
            assertTrue(alice.next(OrderAck.class).accepted());
            bob.place(new MarketOrder(51, "bob", "AAPL", Side.BUY, 4, 2));
            assertTrue(bob.next(OrderAck.class).accepted());
            assertEquals(4, alice.next(TradeEvent.class).trade().quantity());

            alice.send(new CancelOrderRequest("AAPL", 41));
            OrderAck cancelled = alice.next(OrderAck.class);
            assertTrue(cancelled.accepted());
            assertEquals("cancelled", cancelled.reason());

            alice.send(new CancelOrderRequest("AAPL", 41));
            assertFalse(alice.next(OrderAck.class).accepted(), "already cancelled");

            // 100 - 4 sold = 96, none held any more.
            alice.place(new MarketOrder(42, "alice", "AAPL", Side.SELL, 97, 3));
            assertFalse(alice.next(OrderAck.class).accepted());
            alice.place(new LimitOrder(43, "alice", "AAPL", Side.SELL, 96, 236_00, 4));
            assertTrue(alice.next(OrderAck.class).accepted());
        }
    }

    @Test
    void quotesAreBroadcastOnTheEnginesTimer() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            alice.place(new LimitOrder(61, "alice", "TSLA", Side.SELL, 5, 346_00, 1));
            assertTrue(alice.next(OrderAck.class).accepted());
            long deadline = System.currentTimeMillis() + 5_000;
            QuoteEvent quote;
            do {
                quote = alice.next(QuoteEvent.class);
            } while (!(quote.quote().symbol().equals("TSLA") && quote.quote().bestAskCents() == 346_00)
                    && System.currentTimeMillis() < deadline);
            assertEquals(346_00, quote.quote().bestAskCents());
        }
    }

    @Test
    void tradeIdsContinueAcrossRestarts() throws Exception {
        tradeOnce(71, 72);
        server.close();
        start();
        tradeOnce(73, 74);
        server.close();
        Database db = Database.open(dir.resolve("live.db"));
        assertEquals(2, db.read(c -> new TradeDao().findAll(c)).size(), "both trades stored, no id clash");
        start();
    }

    @Test
    void restingOrdersSurviveARestartWithTheirRemainingQuantityAndTimePriority() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient carol = TestClient.loggedIn(server.port(), "carol");
             TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            alice.place(new LimitOrder(81, "alice", "AAPL", Side.SELL, 10, 235_00, 1));
            assertTrue(alice.next(OrderAck.class).accepted());
            carol.place(new LimitOrder(82, "carol", "AAPL", Side.SELL, 10, 235_00, 1)); // same price, later
            assertTrue(carol.next(OrderAck.class).accepted());
            bob.place(new MarketOrder(83, "bob", "AAPL", Side.BUY, 4, 2));
            assertTrue(bob.next(OrderAck.class).accepted());
            assertEquals(81, bob.next(TradeEvent.class).trade().sellOrderId());
        }
        server.close(); // as if the server had crashed: the in-memory book is gone
        start();

        try (TestClient bob = TestClient.loggedIn(server.port(), "bob");
             TestClient alice = new TestClient(server.port())) {
            LoginResponse aliceBalances = alice.login("alice", TestClient.PASSWORD);
            assertEquals(START_SHARES - 4, aliceBalances.shares().get("AAPL"));
            alice.place(new MarketOrder(84, "alice", "AAPL", Side.SELL, 91, 3));
            assertFalse(alice.next(OrderAck.class).accepted(), "6 of alice's 96 shares are still held after the restart");

            bob.place(new MarketOrder(85, "bob", "AAPL", Side.BUY, 6, 4));
            assertTrue(bob.next(OrderAck.class).accepted());
            Trade trade = bob.next(TradeEvent.class).trade();
            assertEquals(81, trade.sellOrderId(), "alice's order kept its place ahead of carol's");
            assertEquals(6, trade.quantity(), "only the unfilled remainder was restored");
        }
        server.close();
        Database db = Database.open(dir.resolve("live.db"));
        OrderRecord alices = db.read(c -> new OrderDao().findById(c, 81L)).orElseThrow();
        assertEquals(OrderRecord.Status.FILLED, alices.status());
        assertEquals(10, alices.filledQuantity());
        assertEquals(OrderRecord.Status.OPEN, db.read(c -> new OrderDao().findById(c, 82L)).orElseThrow().status());
        start();
    }

    @Test
    void marketBuyNeverFillsAbovePriceItHeldCashFor() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            alice.place(new LimitOrder(91, "alice", "AAPL", Side.SELL, 1, 270_00, 1)); // in the band of $234.50
            assertTrue(alice.next(OrderAck.class).accepted());
            alice.place(new LimitOrder(92, "alice", "AAPL", Side.SELL, 1, 200_00, 2));
            assertTrue(alice.next(OrderAck.class).accepted());
            bob.place(new LimitOrder(93, "bob", "AAPL", Side.BUY, 1, 200_00, 3));
            assertTrue(bob.next(OrderAck.class).accepted());
            assertEquals(200_00, bob.next(TradeEvent.class).trade().priceCents()); // last price now $200

            // A market buy now holds cash at most $240 a share (the 20% band), so the $270 ask is out of reach.
            bob.place(new MarketOrder(94, "bob", "AAPL", Side.BUY, 1, 4));
            assertTrue(bob.next(OrderAck.class).accepted());
            OrderAck expired = bob.next(OrderAck.class);
            assertEquals(94, expired.orderId());
            assertFalse(expired.accepted(), "nothing within the protection price");

            alice.send(new CancelOrderRequest("AAPL", 91));
            assertTrue(alice.next(OrderAck.class).accepted(), "the $270 ask never traded");
        }
    }

    private void tradeOnce(long sellId, long buyId) throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            alice.place(new LimitOrder(sellId, "alice", "NVDA", Side.SELL, 1, 183_00, 1));
            assertTrue(alice.next(OrderAck.class).accepted());
            bob.place(new MarketOrder(buyId, "bob", "NVDA", Side.BUY, 1, 2));
            assertTrue(bob.next(OrderAck.class).accepted());
            bob.next(TradeEvent.class);
        }
    }
}
