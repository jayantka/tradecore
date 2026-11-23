package com.tradecore.common.protocol;

/** Server to client: login result; traderId is set when ok. */
public record LoginResponse(boolean ok, String traderId, String reason) implements Message {
}
