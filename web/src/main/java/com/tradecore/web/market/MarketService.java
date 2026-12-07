package com.tradecore.web.market;

import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.Quote;
import com.tradecore.web.market.TradeStore.TradeRow;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Market data for the API and the dashboard: live quotes and books from the
 * exchange feed, with trades, candles and opening prices from the database.
 * Works with either source missing.
 */
@Service
public class MarketService {

    /** A symbol's current market. Prices in cents; 0 means none yet. */
    public record QuoteView(String symbol, long bidCents, long askCents, long lastCents, long openCents,
            long changeCents, double changePercent, long volume, boolean live) {
    }

    /** One bar of a candlestick chart. */
    public record Candle(long startMillis, long openCents, long highCents, long lowCents, long closeCents,
            long volume) {
    }

    private final MarketFeed feed;
    private final TradeStore store;
    private final LongSupplier clock;

    @Autowired
    public MarketService(MarketFeed feed, TradeStore store) {
        this(feed, store, System::currentTimeMillis);
    }

    MarketService(MarketFeed feed, TradeStore store, LongSupplier clock) {
        this.feed = feed;
        this.store = store;
        this.clock = clock;
    }

    /** Listed symbols: the exchange's list when connected, otherwise the ones that have traded. */
    public List<String> symbols() {
        List<String> listed = feed.symbols();
        return listed.isEmpty() ? List.copyOf(new TreeSet<>(store.lastPrices().keySet())) : listed;
    }

    public List<QuoteView> quotes() {
        Map<String, Long> lastTraded = store.lastPrices();
        Map<String, Long> opens = store.openPrices();
        List<QuoteView> views = new ArrayList<>();
        for (String symbol : symbols()) {
            views.add(view(symbol, feed.quote(symbol), lastTraded.getOrDefault(symbol, 0L),
                    opens.getOrDefault(symbol, 0L)));
        }
        return views;
    }

    public Optional<QuoteView> quote(String symbol) {
        return quotes().stream().filter(q -> q.symbol().equals(symbol)).findFirst();
    }

    /** Last price per symbol, live if possible: what positions are valued at. */
    public Map<String, Long> lastPrices() {
        Map<String, Long> prices = new java.util.HashMap<>(store.lastPrices());
        for (String symbol : feed.symbols()) {
            feed.quote(symbol).filter(q -> q.lastPriceCents() > 0)
                    .ifPresent(q -> prices.put(symbol, q.lastPriceCents()));
        }
        return prices;
    }

    public Optional<BookSnapshot> book(String symbol) {
        return feed.book(symbol);
    }

    public List<TradeRow> recentTrades(String symbol, int limit) {
        return store.recentTrades(symbol, Math.clamp(limit, 1, 500));
    }

    /**
     * The last {@code count} bars of {@code seconds} each, ending with the
     * current one. Bars with no trades are left out.
     */
    public List<Candle> candles(String symbol, int seconds, int count) {
        long bucketMillis = Math.clamp(seconds, 1, 3_600) * 1_000L;
        int bars = Math.clamp(count, 1, 500);
        long currentStart = clock.getAsLong() / bucketMillis * bucketMillis;
        long since = currentStart - (bars - 1) * bucketMillis;
        return toCandles(store.tradesSince(symbol, since), bucketMillis);
    }

    /** Groups trades (oldest first) into bars of {@code bucketMillis}. */
    static List<Candle> toCandles(List<TradeRow> trades, long bucketMillis) {
        List<Candle> candles = new ArrayList<>();
        long start = Long.MIN_VALUE;
        long open = 0;
        long high = 0;
        long low = 0;
        long close = 0;
        long volume = 0;
        for (TradeRow t : trades) {
            long bucket = t.timestampMillis() / bucketMillis * bucketMillis;
            if (bucket != start) {
                if (start != Long.MIN_VALUE) {
                    candles.add(new Candle(start, open, high, low, close, volume));
                }
                start = bucket;
                open = t.priceCents();
                high = t.priceCents();
                low = t.priceCents();
                volume = 0;
            }
            high = Math.max(high, t.priceCents());
            low = Math.min(low, t.priceCents());
            close = t.priceCents();
            volume += t.quantity();
        }
        if (start != Long.MIN_VALUE) {
            candles.add(new Candle(start, open, high, low, close, volume));
        }
        return candles;
    }

    private static QuoteView view(String symbol, Optional<Quote> live, long lastTraded, long open) {
        long bid = live.map(Quote::bestBidCents).orElse(0L);
        long ask = live.map(Quote::bestAskCents).orElse(0L);
        long volume = live.map(Quote::volume).orElse(0L);
        long last = live.map(Quote::lastPriceCents).filter(p -> p > 0).orElse(lastTraded);
        long change = open > 0 && last > 0 ? last - open : 0;
        double percent = open > 0 ? Math.round(change * 10_000.0 / open) / 100.0 : 0;
        return new QuoteView(symbol, bid, ask, last, open, change, percent, volume, live.isPresent());
    }
}
