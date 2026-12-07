package com.tradecore.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Side;
import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.OrderAck;
import com.tradecore.common.protocol.PlaceOrderRequest;
import com.tradecore.common.security.OrderSignatures;
import com.tradecore.server.db.Database;
import com.tradecore.server.db.TraderDao;
import com.tradecore.server.db.TraderRecord;
import com.tradecore.server.security.LoginThrottle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(30)
class SecurityTest {

    private static final KeyPair OTHER_KEYS = OrderSignatures.newKeyPair();

    @TempDir
    Path dir;

    private ExchangeServer server;
    private FakeEngine engine;

    @BeforeEach
    void start() throws Exception {
        ExchangeConfig defaults = ExchangeConfig.defaults();
        AtomicReference<FakeEngine> created = new AtomicReference<>();
        server = ExchangeServer.start(new ExchangeConfig(0, dir.resolve("sec.db"), defaults.referencePricesCents(),
                10_000_00, 100), (listener, symbols, next) -> {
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
    void passwordIsStoredOnlyAsASaltedDigest() throws Exception {
        TestClient.loggedIn(server.port(), "alice").close();
        server.close();
        TraderRecord alice = Database.open(dir.resolve("sec.db")).read(c -> new TraderDao().findById(c, "alice"))
                .orElseThrow();
        assertEquals(16, alice.passwordSalt().length);
        assertEquals(32, alice.passwordHash().length);
        String stored = new String(alice.passwordHash(), StandardCharsets.ISO_8859_1);
        assertFalse(stored.contains(TestClient.PASSWORD));
        assertArrayEquals(TestClient.DEFAULT_KEYS.getPublic().getEncoded(), alice.publicKey(), "public key registered");
        start();
    }

    @Test
    void wrongPasswordIsRefusedWithoutSayingWhetherTheUserExists() throws Exception {
        TestClient.loggedIn(server.port(), "alice").close();
        try (TestClient client = new TestClient(server.port())) {
            LoginResponse response = client.login("alice", "not-the-password");
            assertFalse(response.ok());
            assertEquals("wrong username or password", response.reason());
            assertTrue(client.awaitDisconnect());
        }
    }

    @Test
    void repeatedWrongPasswordsLockTheAccount() throws Exception {
        TestClient.loggedIn(server.port(), "alice").close();
        for (int i = 0; i < LoginThrottle.MAX_FAILURES; i++) {
            try (TestClient client = new TestClient(server.port())) {
                assertFalse(client.login("alice", "guess-" + i).ok());
            }
        }
        try (TestClient client = new TestClient(server.port())) {
            LoginResponse response = client.login("alice", TestClient.PASSWORD);
            assertFalse(response.ok(), "even the right password waits out the lockout");
            assertTrue(response.reason().contains("too many failed logins"));
        }
    }

    @Test
    void loginWithoutAPublicKeyOrWithAShortPasswordIsRefused() throws Exception {
        try (TestClient client = new TestClient(server.port())) {
            client.send(new LoginRequest("alice", TestClient.PASSWORD));
            LoginResponse response = client.next(LoginResponse.class);
            assertFalse(response.ok());
            assertTrue(response.reason().contains("public key"));
        }
        try (TestClient client = new TestClient(server.port())) {
            assertFalse(client.login("alice", "abc").ok());
        }
    }

    @Test
    void unsignedForgedAndTamperedOrdersAreRejected() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            LimitOrder order = new LimitOrder(1, "alice", "AAPL", Side.BUY, 10, 100_00, 1);

            alice.send(new PlaceOrderRequest(order, null));
            assertRejectedForSignature(alice.next(OrderAck.class));

            alice.send(new PlaceOrderRequest(order, OrderSignatures.sign(order, OTHER_KEYS.getPrivate())));
            assertRejectedForSignature(alice.next(OrderAck.class));

            byte[] signedForTen = OrderSignatures.sign(order, alice.keys.getPrivate());
            LimitOrder thousand = new LimitOrder(1, "alice", "AAPL", Side.BUY, 1_000, 100_00, 1);
            alice.send(new PlaceOrderRequest(thousand, signedForTen));
            assertRejectedForSignature(alice.next(OrderAck.class));

            alice.place(order);
            assertTrue(alice.next(OrderAck.class).accepted(), "the genuine order still goes through");
        }
        assertEquals(1, engine.nextSubmitted().getOrderId());
        assertTrue(engine.submitted.isEmpty());
    }

    @Test
    void aCapturedSignedOrderCannotBeReplayed() throws Exception {
        try (TestClient alice = TestClient.loggedIn(server.port(), "alice")) {
            MarketOrder order = new MarketOrder(5, "alice", "AAPL", Side.SELL, 1, 1);
            byte[] signature = OrderSignatures.sign(order, alice.keys.getPrivate());
            alice.send(new PlaceOrderRequest(order, signature));
            assertTrue(alice.next(OrderAck.class).accepted());
            alice.send(new PlaceOrderRequest(order, signature));
            assertFalse(alice.next(OrderAck.class).accepted());
        }
    }

    @Test
    void loggingInWithANewKeyReplacesTheOldOne() throws Exception {
        TestClient.loggedIn(server.port(), "alice").close();
        try (TestClient alice = new TestClient(server.port())) {
            alice.keys = OTHER_KEYS;
            assertTrue(alice.login("alice", TestClient.PASSWORD).ok());
            alice.place(new MarketOrder(8, "alice", "AAPL", Side.SELL, 1, 1));
            assertTrue(alice.next(OrderAck.class).accepted());
        }
        server.close();
        byte[] stored = Database.open(dir.resolve("sec.db")).read(c -> new TraderDao().findById(c, "alice"))
                .orElseThrow().publicKey();
        assertNotNull(stored);
        assertArrayEquals(OTHER_KEYS.getPublic().getEncoded(), stored);
        start();
    }

    private static void assertRejectedForSignature(OrderAck ack) {
        assertFalse(ack.accepted());
        assertEquals("order signature does not verify", ack.reason());
    }
}
