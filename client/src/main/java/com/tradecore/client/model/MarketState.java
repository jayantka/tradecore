package com.tradecore.client.model;

import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Trade;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Latest market data per symbol, as seen by the client. Touch only from the Swing thread. */
public final class MarketState {

    public static final long CANDLE_MILLIS = 5_000;
    private static final int MAX_CANDLES = 120;
    private static final int MAX_TAPE = 200;

    private final Map<String, SymbolData> data = new HashMap<>();

    public void onQuote(Quote quote) {
        symbol(quote.symbol()).quote = quote;
    }

    public void onBook(BookSnapshot book) {
        symbol(book.symbol()).book = book;
    }

    public void onTrade(Trade trade) {
        SymbolData d = symbol(trade.symbol());
        d.candles.add(trade.timestampMillis(), trade.priceCents(), trade.quantity());
        d.tape.addFirst(trade);
        if (d.tape.size() > MAX_TAPE) {
            d.tape.pollLast();
        }
        if (d.openPriceCents == 0) {
            d.openPriceCents = trade.priceCents();
        }
        d.lastPriceCents = trade.priceCents();
    }

    public Quote quote(String symbol) {
        return symbol(symbol).quote;
    }

    public BookSnapshot book(String symbol) {
        return symbol(symbol).book;
    }

    public List<CandleSeries.Candle> candles(String symbol) {
        return symbol(symbol).candles.candles();
    }

    /** Newest trade first. */
    public List<Trade> tape(String symbol) {
        return new ArrayList<>(symbol(symbol).tape);
    }

    public long lastPriceCents(String symbol) {
        return symbol(symbol).lastPriceCents;
    }

    /** Price of the first trade this session, used for the change figure. */
    public long openPriceCents(String symbol) {
        return symbol(symbol).openPriceCents;
    }

    private SymbolData symbol(String symbol) {
        return data.computeIfAbsent(symbol, s -> new SymbolData());
    }

    private static final class SymbolData {
        Quote quote;
        BookSnapshot book;
        final CandleSeries candles = new CandleSeries(CANDLE_MILLIS, MAX_CANDLES);
        final Deque<Trade> tape = new ArrayDeque<>();
        long openPriceCents;
        long lastPriceCents;
    }
}
