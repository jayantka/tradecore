package com.tradecore.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.CancelOrderRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.OrderAck;
import com.tradecore.common.protocol.TradeEvent;
import com.tradecore.server.db.Database;
import com.tradecore.server.db.OrderDao;
import com.tradecore.server.db.OrderRecord;
import com.tradecore.server.engine.EngineListener.CloseReason;
import com.tradecore.server.risk.AdminConsole;
import com.tradecore.server.risk.RiskLimits;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Pre-trade risk checks and fund holds, end to end over the socket. AAPL's reference price is $234.50. */
@Timeout(30)
class RiskTest {

    private static final long START_CASH = 10_000_00; // $10,000
    private static final long START_SHARES = 100;

    @TempDir
    Path dir;

    private ExchangeServer server;
    private FakeEngine engine;

    @BeforeEach
    void start() throws Exception {
        ExchangeConfig defaults = ExchangeConfig.defaults();
        AtomicReference<FakeEngine> created = new AtomicReference<>();
        server = ExchangeServer.start(
                new ExchangeConfig(0, dir.resolve("risk.db"), defaults.referencePricesCents(), START_CASH,
                        START_SHARES),
                new RiskLimits(1_000, 50_000_00, 20),
                (listener, symbols, next) -> {
                    created.set(new FakeEngine(listener, symbols, next));
                    return created.get();
                });
        engine = created.get();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void closedMarketRefusesOrdersButNotCancels() throws Exception {
        AdminConsole console = new AdminConsole(server.marketHours(), new PrintStream(new ByteArrayOutputStream()));
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            alice.place(limit(1, "alice", Side.SELL, 10, 235_00));
            assertTrue(alice.next(OrderAck.class).accepted());

            assertEquals("market is closed", console.execute("close"));
            alice.place(limit(2, "alice", Side.SELL, 10, 235_00));
            assertRejected(alice.next(OrderAck.class), "market is closed");

            alice.send(new CancelOrderRequest("AAPL", 1));
            assertEquals(1, engine.cancels.poll(5, java.util.concurrent.TimeUnit.SECONDS).orderId());

            console.execute("open");
            alice.place(limit(2, "alice", Side.SELL, 10, 235_00));
            assertTrue(alice.next(OrderAck.class).accepted(), "rejected id is free to use again");
        }
    }

    @Test
    void invalidOrdersAreRejectedWithTheReason() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            alice.place(new LimitOrder(1, "alice", "GME", Side.BUY, 1, 20_00, 1));
            assertRejected(alice.next(OrderAck.class), "unknown symbol GME");

            alice.place(new MarketOrder(2, "alice", "AAPL", Side.SELL, 1_001, 1));
            assertRejected(alice.next(OrderAck.class), "over the 1000 share limit");

            alice.place(limit(3, "alice", Side.BUY, 1, 300_00));
            assertRejected(alice.next(OrderAck.class), "more than 20% from the last price $234.50");

            alice.place(limit(4, "alice", Side.SELL, 1, 150_00));
            assertRejected(alice.next(OrderAck.class), "more than 20% from the last price");

            alice.place(new LimitOrder(5, "alice", "MSFT", Side.BUY, 200, 418_00, 1));
            assertRejected(alice.next(OrderAck.class), "order value $83600.00 is over the $50000.00 limit");
        }
        assertTrue(engine.submitted.isEmpty());
    }

    @Test
    void ordersBeyondAvailableCashOrSharesAreRejected() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            alice.place(limit(1, "alice", Side.BUY, 43, 234_50)); // $10,083.50 > $10,000
            assertRejected(alice.next(OrderAck.class), "only $10000.00 is available");

            alice.place(new MarketOrder(2, "alice", "AAPL", Side.SELL, 101, 1));
            assertRejected(alice.next(OrderAck.class), "only 100 are available (no short selling)");
        }
    }

    @Test
    void openOrdersHoldFundsSoTheyCannotBeSpentTwice() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            alice.place(limit(1, "alice", Side.BUY, 30, 230_00)); // holds $6,900
            assertTrue(alice.next(OrderAck.class).accepted());
            alice.place(limit(2, "alice", Side.BUY, 30, 230_00)); // another $6,900: too much
            assertRejected(alice.next(OrderAck.class), "only $3100.00 is available");

            alice.place(limit(3, "alice", Side.SELL, 60, 235_00));
            assertTrue(alice.next(OrderAck.class).accepted());
            alice.place(limit(4, "alice", Side.SELL, 60, 235_00));
            assertRejected(alice.next(OrderAck.class), "only 40 are available");

            // Cancelling order 1 frees its cash.
            Order first = engine.nextSubmitted();
            engine.listener.onOrderClosed(first, CloseReason.CANCELLED);
            alice.next(OrderAck.class);
            alice.place(limit(5, "alice", Side.BUY, 30, 230_00));
            assertTrue(alice.next(OrderAck.class).accepted());
        }
    }

    @Test
    void fillsArePaidFromTheHoldAndPriceImprovementIsReturned() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            alice.place(limit(1, "alice", Side.BUY, 40, 240_00)); // holds $9,600 of $10,000
            assertTrue(alice.next(OrderAck.class).accepted());
            bob.place(limit(2, "bob", Side.SELL, 40, 230_00));
            assertTrue(bob.next(OrderAck.class).accepted());
            Order buy = engine.nextSubmitted();
            Order sell = engine.nextSubmitted();

            // Partly filled at a better price than the limit.
            buy.fill(25);
            sell.fill(25);
            engine.listener.onTrade(new Trade(engine.nextTradeId, "AAPL", 1, 2, "alice", "bob", 230_00, 25, 5));
            alice.next(TradeEvent.class);

            // Remaining hold: 15 x $240 = $3,600. Cash: $10,000 - 25 x $230 = $4,250. Available: $650.
            alice.place(limit(3, "alice", Side.BUY, 3, 234_00));
            assertRejected(alice.next(OrderAck.class), "only $650.00 is available");

            engine.listener.onOrderClosed(buy, CloseReason.CANCELLED); // releases the $3,600
            alice.next(OrderAck.class);
            alice.place(limit(4, "alice", Side.BUY, 18, 234_00)); // $4,212 of $4,250
            assertTrue(alice.next(OrderAck.class).accepted());

            // Bob's 25 shares left with the trade; 15 more are still held for his order.
            bob.place(new MarketOrder(5, "bob", "AAPL", Side.SELL, 61, 6));
            assertRejected(bob.next(OrderAck.class), "only 60 are available");
        }
    }

    @Test
    void openLimitOrdersAreRestoredOnRestartAndKeepHoldingTheirFunds() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            alice.place(limit(1, "alice", Side.BUY, 40, 234_00)); // holds $9,360
            assertTrue(alice.next(OrderAck.class).accepted());
            alice.place(new MarketOrder(2, "alice", "AAPL", Side.SELL, 5, 2)); // the fake engine never finishes it
            assertTrue(alice.next(OrderAck.class).accepted());
        }
        server.close();
        start();

        Order restored = engine.submitted.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(1, restored.getOrderId(), "the limit order went back to the engine");
        assertEquals(40, restored.getQuantity());
        assertEquals(null, engine.submitted.poll(), "a market order is never restored");

        Database db = Database.open(dir.resolve("risk.db"));
        assertEquals(OrderRecord.Status.OPEN, db.read(c -> new OrderDao().findById(c, 1L)).orElseThrow().status());
        assertEquals(OrderRecord.Status.EXPIRED, db.read(c -> new OrderDao().findById(c, 2L)).orElseThrow().status());
        try (TestClient alice = new TestClient(server.port())) {
            LoginResponse response = alice.login("alice", TestClient.PASSWORD);
            assertEquals(START_CASH, response.cashCents(), "nothing traded");
            alice.place(limit(3, "alice", Side.BUY, 40, 234_00));
            assertRejected(alice.next(OrderAck.class), "is available"); // the restored order still holds $9,360
            alice.place(new MarketOrder(4, "alice", "AAPL", Side.SELL, 100, 4));
            assertTrue(alice.next(OrderAck.class).accepted(), "the expired sell's shares are free again");
        }
    }

    @Test
    void priceBandFollowsTheLastTrade() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice");
             TestClient bob = TestClient.loggedIn(server.port(), "bob")) {
            engine.listener.onTrade(new Trade(engine.nextTradeId, "AAPL", 0, 0, "alice", "bob", 270_00, 1, 1));
            alice.next(TradeEvent.class);
            alice.place(limit(1, "alice", Side.BUY, 1, 300_00)); // within 20% of $270, not of $234.50
            assertTrue(alice.next(OrderAck.class).accepted());
        }
    }

    private static Order limit(long id, String trader, Side side, long quantity, long priceCents) {
        return new LimitOrder(id, trader, "AAPL", side, quantity, priceCents, id);
    }

    private static void assertRejected(OrderAck ack, String reasonPart) {
        assertFalse(ack.accepted(), "expected a rejection containing: " + reasonPart);
        assertTrue(ack.reason().contains(reasonPart), "reason was: " + ack.reason());
    }
}
