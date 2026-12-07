package com.tradecore.common.security;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Order;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

/**
 * RSA signatures on orders, shared by clients (which sign) and the server
 * (which verifies). A signature covers every field of a new order, in a fixed
 * byte layout, so changing any of them, or sending it under another trader's
 * key, makes verification fail. The order id is covered too, and the server
 * never accepts an id twice, so a captured order cannot be replayed.
 *
 * <p>Clients send their public key (X.509 encoded, {@link PublicKey#getEncoded()})
 * in the {@code LoginRequest}; orders on that connection must verify against it.
 */
public final class OrderSignatures {

    public static final String KEY_ALGORITHM = "RSA";
    public static final String SIGNATURE_ALGORITHM = "SHA256withRSA";
    public static final int KEY_BITS = 2048;
    private static final String PAYLOAD_VERSION = "TradeCore-order-v1";

    private OrderSignatures() {
    }

    public static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance(KEY_ALGORITHM);
            generator.initialize(KEY_BITS);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("RSA is not available", e);
        }
    }

    /** Signs a new order with the trader's private key. */
    public static byte[] sign(Order order, PrivateKey key) {
        try {
            Signature signer = Signature.getInstance(SIGNATURE_ALGORITHM);
            signer.initSign(key);
            signer.update(payload(order));
            return signer.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("could not sign order " + order.getOrderId(), e);
        }
    }

    /** True only if {@code signature} is the given key's signature over exactly this order. */
    public static boolean verify(Order order, byte[] signature, PublicKey key) {
        if (order == null || signature == null || key == null) {
            return false;
        }
        try {
            Signature verifier = Signature.getInstance(SIGNATURE_ALGORITHM);
            verifier.initVerify(key);
            verifier.update(payload(order));
            return verifier.verify(signature);
        } catch (GeneralSecurityException | RuntimeException e) {
            return false;
        }
    }

    /** Decodes a public key sent as {@link PublicKey#getEncoded()}. */
    public static PublicKey decodePublicKey(byte[] encoded) throws GeneralSecurityException {
        if (encoded == null) {
            throw new GeneralSecurityException("no public key");
        }
        return KeyFactory.getInstance(KEY_ALGORITHM).generatePublic(new X509EncodedKeySpec(encoded));
    }

    /**
     * The exact bytes that are signed: a version tag, then every field the
     * trader chose, in a fixed order. Filled quantity is not included; the
     * engine changes it after the order is sent.
     */
    static byte[] payload(Order order) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(128);
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF(PAYLOAD_VERSION);
            out.writeLong(order.getOrderId());
            out.writeUTF(order.getTraderId());
            out.writeUTF(order.getSymbol());
            out.writeUTF(order.getSide().name());
            boolean limit = order instanceof LimitOrder;
            out.writeUTF(limit ? "LIMIT" : "MARKET");
            out.writeLong(order.getQuantity());
            out.writeLong(limit ? ((LimitOrder) order).getLimitPriceCents() : 0);
            out.writeLong(order.getTimestampMillis());
            out.flush();
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
