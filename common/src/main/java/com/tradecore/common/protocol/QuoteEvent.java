package com.tradecore.common.protocol;

import com.tradecore.common.model.Quote;

/** Server to all clients: latest top-of-book for one symbol. */
public record QuoteEvent(Quote quote) implements Message {
}
