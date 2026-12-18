package com.tradecore.engine;

import com.tradecore.common.exception.InvalidOrderException;
import com.tradecore.common.exception.MarketClosedException;
import com.tradecore.common.marketdata.BookListener;
import com.tradecore.common.marketdata.QuoteListener;
import com.tradecore.common.marketdata.TradeListener;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Trade;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The exchange's matching engine: one {@link OrderBook} and one matching
 * thread per listed symbol, plus a market data feed.
 *
 * <p>Typical use from the server:
 * <pre>{@code
 * MatchingEngine engine = new MatchingEngine(List.of("AAPL", "MSFT"));
 * engine.addTradeListener(trade -> settlementQueue.add(trade));   // Observer, as a lambda
 * engine.addQuoteListener(quote -> broadcast(new QuoteEvent(quote)));
 * engine.start();
 *
 * engine.submit(order).thenAccept(result -> sendAck(result));     // called from any thread
 * }</pre>
 *
 * <p><b>Threading.</b> {@link #submit} and {@link #cancel} are safe to call from
 * any number of threads; they only put a command on the symbol's queue and
 * return a {@link CompletableFuture}. Trade listeners and the futures run on
 * the symbol's matching thread, and quote and book listeners run on the market
 * data thread, so listeners must be quick: hand slow work (database, sockets)
 * to another thread.
 */
public final class MatchingEngine implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(MatchingEngine.class);

    public static final Duration DEFAULT_PUBLISH_INTERVAL = Duration.ofMillis(250);
    public static final int DEFAULT_DEPTH = 10;
    private static final long STOP_TIMEOUT_MILLIS = 5_000;
    /**
     * A symbol whose book has not changed is re-published only every this many
     * intervals (1 s at the default 250 ms), so many quiet symbols do not flood
     * clients, while quotes still arrive often enough for bots not to treat them as stale.
     */
    static final int HEARTBEAT_INTERVALS = 4;

    private final Map<String, SymbolMatcher> matchers = new LinkedHashMap<>();
    private final Duration publishInterval;
    private final AtomicLong tradeIds = new AtomicLong();

    private final List<TradeListener> tradeListeners = new CopyOnWriteArrayList<>();
    private final List<QuoteListener> quoteListeners = new CopyOnWriteArrayList<>();
    private final List<BookListener> bookListeners = new CopyOnWriteArrayList<>();

    private final ScheduledExecutorService marketData;
    /** Snapshot version last published per symbol; touched only by the market data thread. */
    private final Map<String, Long> publishedVersions = new HashMap<>();
    private long publishCount;
    private volatile boolean open;
    private boolean started;

    /** An engine with the default clock, publish interval and depth. */
    public MatchingEngine(Collection<String> symbols) {
        this(symbols, DEFAULT_PUBLISH_INTERVAL, DEFAULT_DEPTH, System::currentTimeMillis);
    }

    /**
     * @param publishInterval how often quotes and book snapshots are published
     * @param depth           price levels per side in each book snapshot
     * @param clock           current time in epoch milliseconds
     */
    public MatchingEngine(Collection<String> symbols, Duration publishInterval, int depth, LongSupplier clock) {
        if (symbols.isEmpty()) {
            throw new IllegalArgumentException("at least one symbol is required");
        }
        if (publishInterval.isNegative() || publishInterval.isZero()) {
            throw new IllegalArgumentException("publish interval must be positive");
        }
        this.publishInterval = publishInterval;
        for (String symbol : symbols) {
            OrderBook<Order> book = new OrderBook<>(symbol, tradeIds::incrementAndGet, clock);
            if (matchers.putIfAbsent(symbol, new SymbolMatcher(book, this::fireTrade, depth)) != null) {
                throw new IllegalArgumentException("symbol listed twice: " + symbol);
            }
        }
        this.marketData = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "market-data");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Starts the matching threads and the market data feed, and opens the market. */
    public synchronized void start() {
        if (started) {
            throw new IllegalStateException("engine already started");
        }
        started = true;
        matchers.values().forEach(SymbolMatcher::start);
        long period = publishInterval.toMillis();
        marketData.scheduleAtFixedRate(this::publishMarketData, period, period, TimeUnit.MILLISECONDS);
        open = true;
        LOG.info("Matching engine open for {}", matchers.keySet());
    }

    /**
     * Queues an order for matching.
     *
     * @return completes on the matching thread with the result, or exceptionally
     *         with {@link InvalidOrderException} (for example a duplicate id) or
     *         {@link MarketClosedException} if the engine closed first
     * @throws MarketClosedException if the engine is not open
     * @throws InvalidOrderException if the symbol is not listed
     */
    public CompletableFuture<MatchResult> submit(Order order) throws MarketClosedException, InvalidOrderException {
        SymbolMatcher matcher = matcherFor(order.getSymbol());
        CompletableFuture<MatchResult> result = new CompletableFuture<>();
        matcher.enqueue(new SymbolMatcher.Submit(order, result));
        return result;
    }

    /**
     * Queues a cancel for a resting order.
     *
     * @return completes with the removed order, or empty if it was not resting
     *         (already filled, already cancelled, or unknown)
     */
    public CompletableFuture<Optional<Order>> cancel(String symbol, long orderId)
            throws MarketClosedException, InvalidOrderException {
        SymbolMatcher matcher = matcherFor(symbol);
        CompletableFuture<Optional<Order>> result = new CompletableFuture<>();
        matcher.enqueue(new SymbolMatcher.Cancel(orderId, result));
        return result;
    }

    /** Listed symbols, in the order they were given. */
    public List<String> symbols() {
        return List.copyOf(matchers.keySet());
    }

    public boolean isOpen() {
        return open;
    }

    /** Latest top-of-book for a symbol, for example to send a client on login. */
    public Quote quote(String symbol) throws InvalidOrderException {
        return listed(symbol).latestQuote();
    }

    /** Latest depth snapshot for a symbol. */
    public BookSnapshot book(String symbol) throws InvalidOrderException {
        return listed(symbol).latestBook();
    }

    // ---- Observer registration (pass lambdas) ----

    public void addTradeListener(TradeListener listener) {
        tradeListeners.add(listener);
    }

    public void addQuoteListener(QuoteListener listener) {
        quoteListeners.add(listener);
    }

    public void addBookListener(BookListener listener) {
        bookListeners.add(listener);
    }

    public void removeTradeListener(TradeListener listener) {
        tradeListeners.remove(listener);
    }

    public void removeQuoteListener(QuoteListener listener) {
        quoteListeners.remove(listener);
    }

    public void removeBookListener(BookListener listener) {
        bookListeners.remove(listener);
    }

    /**
     * Closes the market: new orders are refused, orders already queued are
     * still matched, then the threads stop.
     */
    @Override
    public synchronized void close() {
        if (!open) {
            return;
        }
        open = false;
        marketData.shutdownNow();
        for (SymbolMatcher matcher : matchers.values()) {
            try {
                matcher.stop(STOP_TIMEOUT_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        LOG.info("Matching engine closed");
    }

    // ---- internals ----

    private SymbolMatcher matcherFor(String symbol) throws MarketClosedException, InvalidOrderException {
        if (!open) {
            throw new MarketClosedException("market is closed");
        }
        return listed(symbol);
    }

    private SymbolMatcher listed(String symbol) throws InvalidOrderException {
        SymbolMatcher matcher = matchers.get(symbol);
        if (matcher == null) {
            throw new InvalidOrderException("unknown symbol: " + symbol);
        }
        return matcher;
    }

    /** Runs on a matching thread for every trade. */
    private void fireTrade(Trade trade) {
        deliver(tradeListeners, listener -> listener.onTrade(trade));
    }

    /** Runs on the market data thread every publish interval. */
    private void publishMarketData() {
        boolean heartbeat = publishCount++ % HEARTBEAT_INTERVALS == 0;
        for (SymbolMatcher matcher : matchers.values()) {
            long version = matcher.version();
            Long published = publishedVersions.put(matcher.symbol(), version);
            if (!heartbeat && published != null && published == version) {
                continue; // nothing changed since the last publish
            }
            Quote quote = matcher.latestQuote();
            BookSnapshot book = matcher.latestBook();
            deliver(quoteListeners, listener -> listener.onQuote(quote));
            deliver(bookListeners, listener -> listener.onBook(book));
        }
    }

    /** One broken listener must not stop the others or kill the calling thread. */
    private static <L> void deliver(List<L> listeners, Consumer<L> call) {
        for (L listener : listeners) {
            try {
                call.accept(listener);
            } catch (RuntimeException e) {
                LOG.warn("Engine listener failed", e);
            }
        }
    }
}
