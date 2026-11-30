package com.tradecore.common.model;

import java.io.Serializable;

/** One price level of an order book: total resting quantity at a price. */
public record BookLevel(long priceCents, long quantity, int orderCount) implements Serializable {
}
