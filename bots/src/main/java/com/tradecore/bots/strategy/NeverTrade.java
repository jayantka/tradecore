package com.tradecore.bots.strategy;

import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;

/** Baseline: stays in cash. A strategy that cannot beat this after costs is losing money. */
public final class NeverTrade implements TradingStrategy {

    private final String symbol;

    public NeverTrade(String symbol) {
        this.symbol = symbol;
    }

    @Override
    public String name() {
        return "Never trade";
    }

    @Override
    public String symbol() {
        return symbol;
    }

    @Override
    public void onTick(MarketTick tick, OrderSink orders) {
        // Deliberately nothing.
    }
}
