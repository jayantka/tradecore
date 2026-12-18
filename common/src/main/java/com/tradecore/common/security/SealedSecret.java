package com.tradecore.common.security;

import java.io.Serializable;

/**
 * A password encrypted for the exchange, as in the "public key cryptography is
 * slow, so exchange an AES key" pattern from the Java Security lecture:
 *
 * <ul>
 *   <li>{@code wrappedKey}: a one-time AES key, encrypted with the server's RSA public key;</li>
 *   <li>{@code iv}: the random starting value for this AES encryption;</li>
 *   <li>{@code ciphertext}: the password, encrypted with the AES key.</li>
 * </ul>
 *
 * Only the holder of the server's private key can unwrap the AES key, so only
 * the exchange can read the password, even if someone records the network traffic.
 */
public record SealedSecret(byte[] wrappedKey, byte[] iv, byte[] ciphertext) implements Serializable {
}
