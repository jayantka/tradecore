package com.tradecore.server.net;

import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.Message;

/** What a client connection asks of the exchange. Called on that client's reader thread. */
public interface RequestHandler {

    /** The exchange's RSA public key, sent to every client in its {@code ServerHello}. */
    byte[] serverPublicKey();

    /** The first message on every connection. The connection closes unless the response is ok. */
    LoginResponse login(ClientConnection connection, LoginRequest request);

    /** Any later message from a logged-in client. */
    void handle(ClientConnection connection, Message message);

    /** The connection closed, for whatever reason. Called once. */
    void disconnected(ClientConnection connection);
}
