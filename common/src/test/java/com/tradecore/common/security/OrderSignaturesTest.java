package com.tradecore.common.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Side;
import java.security.KeyPair;
import org.junit.jupiter.api.Test;

class OrderSignaturesTest {

    private static final KeyPair ALICE = OrderSignatures.newKeyPair();
    private static final KeyPair MALLORY = OrderSignatures.newKeyPair();

    private final LimitOrder order = new LimitOrder(42, "alice", "AAPL", Side.BUY, 10, 150_00, 1_000);

    @Test
    void signatureVerifiesWithTheSignersKeyOnly() {
        byte[] signature = OrderSignatures.sign(order, ALICE.getPrivate());
        assertTrue(OrderSignatures.verify(order, signature, ALICE.getPublic()));
        assertFalse(OrderSignatures.verify(order, signature, MALLORY.getPublic()));
    }

    @Test
    void changingAnyFieldBreaksTheSignature() {
        byte[] signature = OrderSignatures.sign(order, ALICE.getPrivate());
        Order[] tampered = {
            new LimitOrder(43, "alice", "AAPL", Side.BUY, 10, 150_00, 1_000),
            new LimitOrder(42, "bob", "AAPL", Side.BUY, 10, 150_00, 1_000),
            new LimitOrder(42, "alice", "MSFT", Side.BUY, 10, 150_00, 1_000),
            new LimitOrder(42, "alice", "AAPL", Side.SELL, 10, 150_00, 1_000),
            new LimitOrder(42, "alice", "AAPL", Side.BUY, 11, 150_00, 1_000),
            new LimitOrder(42, "alice", "AAPL", Side.BUY, 10, 150_01, 1_000),
            new LimitOrder(42, "alice", "AAPL", Side.BUY, 10, 150_00, 1_001),
            new MarketOrder(42, "alice", "AAPL", Side.BUY, 10, 1_000),
        };
        for (Order changed : tampered) {
            assertFalse(OrderSignatures.verify(changed, signature, ALICE.getPublic()), changed.toString());
        }
    }

    @Test
    void fillsDoNotAffectTheSignature() {
        byte[] signature = OrderSignatures.sign(order, ALICE.getPrivate());
        order.fill(3);
        assertTrue(OrderSignatures.verify(order, signature, ALICE.getPublic()));
    }

    @Test
    void publicKeyRoundTripsThroughItsEncoding() throws Exception {
        assertEquals(ALICE.getPublic(), OrderSignatures.decodePublicKey(ALICE.getPublic().getEncoded()));
    }

    @Test
    void missingOrGarbageInputsNeverVerify() {
        assertFalse(OrderSignatures.verify(order, null, ALICE.getPublic()));
        assertFalse(OrderSignatures.verify(order, new byte[] {1, 2, 3}, ALICE.getPublic()));
        assertFalse(OrderSignatures.verify(order, OrderSignatures.sign(order, ALICE.getPrivate()), null));
    }
}
