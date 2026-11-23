package com.tradecore.common.protocol;

import com.tradecore.common.model.Trade;

/** Server to all clients: a trade happened. */
public record TradeEvent(Trade trade) implements Message {
}
