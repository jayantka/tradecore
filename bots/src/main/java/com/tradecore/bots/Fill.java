package com.tradecore.bots;

import com.tradecore.common.model.Side;

/** One of the bot's own orders trading (fully or partly). */
public record Fill(String symbol, Side side, long quantity, long priceCents, long orderId, long timestampMillis) {
}
