package com.tradecore.common.protocol;

/** Client to server: cancel the rest of a resting order. */
public record CancelOrderRequest(String symbol, long orderId) implements Message {
}
