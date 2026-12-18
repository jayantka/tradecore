package com.tradecore.common.protocol;

/**
 * Server to client: the first message on every connection, sent before the
 * client logs in.
 *
 * <p>{@code serverPublicKey} is the exchange's RSA public key
 * ({@code PublicKey.getEncoded()}). The client uses it to encrypt the password
 * (see {@code CredentialCipher}) and shows its fingerprint, so the trader can
 * tell it is talking to the real exchange. {@code nonce} is fresh random bytes
 * for this connection only: the encrypted password is bound to it, so a
 * recorded login cannot be replayed on another connection.
 */
public record ServerHello(byte[] serverPublicKey, byte[] nonce) implements Message {
}
