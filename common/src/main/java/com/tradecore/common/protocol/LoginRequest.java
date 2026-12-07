package com.tradecore.common.protocol;

/**
 * Client to server: first message on a new connection. {@code publicKey} is
 * the client's RSA public key ({@code PublicKey.getEncoded()}); every order on
 * this connection must be signed with the matching private key
 * (see {@code com.tradecore.common.security.OrderSignatures}).
 */
public record LoginRequest(String username, String password, byte[] publicKey) implements Message {

    /** A login without a key; the server refuses it, since orders could not be verified. */
    public LoginRequest(String username, String password) {
        this(username, password, null);
    }
}
