package com.tradecore.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.BookEvent;
import com.tradecore.common.protocol.CancelOrderRequest;
import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.OrderAck;
import com.tradecore.common.protocol.PlaceOrderRequest;
import com.tradecore.common.protocol.QuoteEvent;
import com.tradecore.common.protocol.TradeEvent;
import com.tradecore.server.db.Database;
import com.tradecore.server.db.OrderDao;
import com.tradecore.server.db.OrderRecord;
import com.tradecore.server.db.TraderDao;
import com.tradecore.server.engine.EngineListener.CloseReason;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(30)
class ExchangeServerTest {

    @TempDir
    Path dir;

    private ExchangeServer server;
    private FakeEngine engine;

    @BeforeEach
    void start() throws Exception {
        startServer();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private void startServer() throws Exception {
        ExchangeConfig defaults = ExchangeConfig.defaults();
        ExchangeConfig config = new ExchangeConfig(0, dir.resolve("exchange.db"), defaults.referencePricesCents(),
                10_000_00, 100);
        AtomicReference<FakeEngine> created = new AtomicReference<>();
        server = ExchangeServer.start(config, (listener, symbols, nextTradeId) -> {
            created.set(new FakeEngine(listener, symbols, nextTradeId));
            return created.get();
        });
        engine = created.get();
    }

    @Test
    void loginRegistersANewTraderWithStartingBalances() throws Exception {
        try (TestClient client = new TestClient(server.port())) {
            client.send(new LoginRequest("alice", "pw"));
            LoginResponse response = client.next(LoginResponse.class);
            assertTrue(response.ok());
            assertEquals("alice", response.traderId());
            assertEquals(List.of("AAPL", "MSFT", "NVDA", "TSLA"), response.symbols());
            assertEquals(10_000_00, response.cashCents());
            assertEquals(100L, response.shares().get("AAPL"));
        }
        Database db = Database.open(dir.resolve("exchange.db"));
        assertTrue(db.read(c -> new TraderDao().findById(c, "alice")).isPresent());
    }

    @Test
    void anythingBeforeLoginIsRefusedAndDisconnected() throws Exception {
        try (TestClient client = new TestClient(server.port())) {
            client.send(new CancelOrderRequest("AAPL", 1));
            assertFalse(client.next(LoginResponse.class).ok());
            assertTrue(client.awaitDisconnect());
        }
    }

    @Test
    void badUsernameIsRefused() throws Exception {
        try (TestClient client = new TestClient(server.port())) {
            client.send(new LoginRequest("no spaces allowed", "pw"));
            assertFalse(client.next(LoginResponse.class).ok());
            assertTrue(client.awaitDisconnect());
        }
    }

    @Test
    void classesOutsideTheProtocolAreNeverDeserialized() throws Exception {
        try (TestClient client = TestClient.loggedIn(server.port(), "alice")) {
            client.send(new java.util.concurrent.atomic.AtomicLong(7)); // serializable, but not allowed
            assertTrue(client.awaitDisconnect(), "server drops the connection");
        }
    }

    @Test
    void acceptedOrderIsAcknowledgedRecordedAndHandedToTheEngine() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            LimitOrder order = new LimitOrder(101, "alice", "AAPL", Side.BUY, 10, 150_00, 1);
            alice.send(new PlaceOrderRequest(order, new byte[] {1, 2}));

            OrderAck ack = alice.next(OrderAck.class);
            assertEquals(101, ack.orderId());
            assertTrue(ack.accepted());
            Order submitted = engine.nextSubmitted();
            assertEquals(101, submitted.getOrderId());

            server.close(); // drains the settlement queue
            Database db = Database.open(dir.resolve("exchange.db"));
            OrderRecord stored = db.read(c -> new OrderDao().findById(c, 101L)).orElseThrow();
            assertEquals(OrderRecord.Status.OPEN, stored.status());
            assertEquals(150_00, stored.limitPriceCents());
        }
        startServer();
    }

    @Test
    void ordersForSomeoneElseOrWithAReusedIdAreRejected() throws Exception {
        try (TestClient mallory = TestClient.loggedIn(server.port(), "mallory");
             TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            mallory.send(new PlaceOrderRequest(new MarketOrder(5, "alice", "AAPL", Side.SELL, 10, 1), null));
            OrderAck spoofed = mallory.next(OrderAck.class);
            assertFalse(spoofed.accepted());
            assertTrue(spoofed.reason().contains("you are mallory"), spoofed.reason());

            alice.send(new PlaceOrderRequest(new MarketOrder(6, "alice", "AAPL", Side.SELL, 10, 1), null));
            assertTrue(alice.next(OrderAck.class).accepted());
            alice.send(new PlaceOrderRequest(new MarketOrder(6, "alice", "AAPL", Side.SELL, 10, 2), null));
            OrderAck replay = alice.next(OrderAck.class);
            assertFalse(replay.accepted());
            assertTrue(replay.reason().contains("already used"), replay.reason());
        }
        assertEquals(6, engine.nextSubmitted().getOrderId());
        assertTrue(engine.submitted.isEmpty(), "rejected orders never reach the engine");
    }

    @Test
    void tradesSettleAndAreBroadcastToEveryClient() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient bob = TestClient.loggedIn(server.port(), "bob");
             TestClient watcher = TestClient.loggedIn(server.port(), "carol")) {
            alice.send(new PlaceOrderRequest(new LimitOrder(1, "alice", "AAPL", Side.BUY, 10, 100_00, 1), null));
            bob.send(new PlaceOrderRequest(new LimitOrder(2, "bob", "AAPL", Side.SELL, 10, 100_00, 2), null));
            alice.next(OrderAck.class);
            bob.next(OrderAck.class);

            Trade trade = new Trade(engine.nextTradeId, "AAPL", 1, 2, "alice", "bob", 100_00, 10, 3);
            engine.listener.onTrade(trade);
            engine.listener.onQuote(new Quote("AAPL", 99_00, 101_00, 100_00, 10, 4));
            engine.listener.onBook(new BookSnapshot("AAPL", List.of(), List.of(), 4));

            for (TestClient client : List.of(alice, bob, watcher)) {
                assertEquals(trade, client.next(TradeEvent.class).trade());
                assertEquals(100_00, client.next(QuoteEvent.class).quote().lastPriceCents());
                assertEquals("AAPL", client.next(BookEvent.class).book().symbol());
            }
        }
        // Next login shows the settled balances.
        try (TestClient alice = new TestClient(server.port())) {
            alice.send(new LoginRequest("alice", "pw"));
            LoginResponse response = alice.next(LoginResponse.class);
            assertEquals(10_000_00 - 1_000_00, response.cashCents());
            assertEquals(110L, response.shares().get("AAPL"));
        }
    }

    @Test
    void unsettleableTradeIsNotBroadcast() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            // Bob owns 100 AAPL, not 1,000.
            engine.listener.onTrade(new Trade(1, "AAPL", 1, 2, "alice", "bob", 1_00, 1_000, 3));
            engine.listener.onQuote(new Quote("AAPL", 0, 0, 0, 0, 4));
            QuoteEvent quote = alice.next(QuoteEvent.class);
            assertEquals("AAPL", quote.quote().symbol());
        }
        try (TestClient bob = new TestClient(server.port())) {
            bob.send(new LoginRequest("bob", "pw"));
            assertEquals(100L, bob.next(LoginResponse.class).shares().get("AAPL"));
        }
    }

    @Test
    void cancelIsRoutedToTheEngineAndConfirmedToTheOwner() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            LimitOrder order = new LimitOrder(9, "alice", "MSFT", Side.SELL, 5, 500_00, 1);
            alice.send(new PlaceOrderRequest(order, null));
            alice.next(OrderAck.class);

            bob.send(new CancelOrderRequest("MSFT", 9));
            OrderAck notYours = bob.next(OrderAck.class);
            assertFalse(notYours.accepted());

            alice.send(new CancelOrderRequest("MSFT", 9));
            FakeEngine.Cancel cancel = engine.cancels.poll(5, TimeUnit.SECONDS);
            assertEquals(new FakeEngine.Cancel("alice", "MSFT", 9), cancel);
            engine.listener.onOrderClosed(engine.nextSubmitted(), CloseReason.CANCELLED);

            OrderAck done = alice.next(OrderAck.class);
            assertEquals(9, done.orderId());
            assertTrue(done.accepted());
            assertEquals("cancelled", done.reason());

            alice.send(new CancelOrderRequest("MSFT", 9));
            assertFalse(alice.next(OrderAck.class).accepted(), "no longer open");
        }
    }

    @Test
    void ordersAreRefusedWhileNoEngineIsConnected() throws Exception {
        server.close();
        ExchangeConfig defaults = ExchangeConfig.defaults();
        server = ExchangeServer.start(new ExchangeConfig(0, dir.resolve("offline.db"), defaults.referencePricesCents(),
                1_000_00, 10), (l, s, n) -> new com.tradecore.server.engine.OfflineEngine());
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            alice.send(new PlaceOrderRequest(new MarketOrder(1, "alice", "AAPL", Side.BUY, 1, 1), null));
            OrderAck ack = alice.next(OrderAck.class);
            assertFalse(ack.accepted());
            assertTrue(ack.reason().contains("not connected"));
        }
    }

    @Test
    void usedOrderIdsSurviveARestart() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            alice.send(new PlaceOrderRequest(new MarketOrder(77, "alice", "AAPL", Side.BUY, 1, 1), null));
            assertTrue(alice.next(OrderAck.class).accepted());
        }
        server.close();
        startServer();
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            alice.send(new PlaceOrderRequest(new MarketOrder(77, "alice", "AAPL", Side.BUY, 1, 9), null));
            assertFalse(alice.next(OrderAck.class).accepted());
        }
    }
}
