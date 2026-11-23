package com.tradecore.common.protocol;

import com.tradecore.common.model.Order;

/** Client to server: a new order plus the client's RSA signature over it. */
public record PlaceOrderRequest(Order order, byte[] signature) implements Message {
}
