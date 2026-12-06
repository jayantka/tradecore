package com.tradecore.bots;

/**
 * One price update handed to a strategy. Live, it comes from a quote; in a
 * backtest, from a historical bar's close (bid and ask both equal the close).
 */
public record MarketTick(String symbol, long timestampMillis, long lastCents, long bidCents, long askCents) {
}
