package com.tradecore.bots.backtest;

import java.time.LocalDate;

/** One day of price history; prices in cents. */
public record HistoricalBar(LocalDate date, long open, long high, long low, long close, long volume) {
}
