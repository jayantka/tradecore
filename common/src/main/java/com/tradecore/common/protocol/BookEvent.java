package com.tradecore.common.protocol;

import com.tradecore.common.model.BookSnapshot;

/** Server to all clients: order book depth for one symbol. */
public record BookEvent(BookSnapshot book) implements Message {
}
