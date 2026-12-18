package com.tradecore.bots.strategy;

import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;

/** Baseline: buys a fixed number of shares on the first tick and never trades again. */
public final class BuyAndHold implements TradingStrategy {

    private final String symbol;
    private final long quantity;
    private boolean bought;

    public BuyAndHold(String symbol, long quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        this.symbol = symbol;
        this.quantity = quantity;
    }

    @Override
    public String name() {
        return "Buy and hold";
    }

    @Override
    public String symbol() {
        return symbol;
    }

    @Override
    public void onTick(MarketTick tick, OrderSink orders) {
        if (!bought) {
            orders.buyMarket(symbol, quantity);
            bought = true;
        }
    }
}
