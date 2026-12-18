package com.tradecore.common.protocol;

import com.tradecore.common.security.SealedSecret;

/**
 * Client to server: the login, sent after the {@link ServerHello}.
 *
 * <p>The password never travels as plain text: it is sealed with the server's
 * public key and the connection's nonce (see
 * {@code com.tradecore.common.security.CredentialCipher}). {@code publicKey} is
 * the client's own RSA public key ({@code PublicKey.getEncoded()}); every order
 * on this connection must be signed with the matching private key (see
 * {@code com.tradecore.common.security.OrderSignatures}).
 */
public record LoginRequest(String username, SealedSecret password, byte[] publicKey, Mode mode) implements Message {

    /** What the trader means to do. */
    public enum Mode {
        /** Sign in to an existing account; an unknown username is an error. */
        SIGN_IN,
        /** Create a new account; a username that is taken is an error. */
        CREATE_ACCOUNT,
        /** Sign in, creating the account if it does not exist yet (bots and the web dashboard). */
        SIGN_IN_OR_CREATE
    }

    public LoginRequest {
        mode = mode == null ? Mode.SIGN_IN : mode;
    }
}
