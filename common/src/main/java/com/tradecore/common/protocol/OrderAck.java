package com.tradecore.common.protocol;

/** Server to client: whether an order or cancel was accepted, and why not. */
public record OrderAck(long orderId, boolean accepted, String reason) implements Message {
}
