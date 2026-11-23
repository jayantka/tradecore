package com.tradecore.common.protocol;

/** Client to server: first message on a new connection. */
public record LoginRequest(String username, String password) implements Message {
}
