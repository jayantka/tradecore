package com.tradecore.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.exception.InvalidOrderException;
import com.tradecore.common.exception.MarketClosedException;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MatchingEngineTest {

    private static final List<String> SYMBOLS = List.of("AAPL", "MSFT", "TSLA");
    private static final long TIMEOUT_SECONDS = 10;

    private final AtomicLong orderIds = new AtomicLong();
    private MatchingEngine engine;

    @BeforeEach
    void startEngine() {
        engine = new MatchingEngine(SYMBOLS, Duration.ofMillis(20), 5, System::currentTimeMillis);
    }

    @AfterEach
    void stopEngine() {
        engine.close();
    }

    @Test
    void matchesOrdersAndTellsTradeListeners() throws Exception {
        ConcurrentLinkedQueue<Trade> trades = new ConcurrentLinkedQueue<>();
        engine.addTradeListener(trades::add);
        engine.start();

        MatchResult sell = await(engine.submit(limit("AAPL", "bob", Side.SELL, 10, 15_000)));
        MatchResult buy = await(engine.submit(limit("AAPL", "alice", Side.BUY, 10, 15_100)));

        assertEquals(OrderStatus.RESTING, sell.status());
        assertEquals(OrderStatus.FILLED, buy.status());
        assertEquals(buy.trades(), List.copyOf(trades));
        assertEquals(15_000, trades.peek().priceCents());
    }

    @Test
    void eachSymbolHasItsOwnBookOnTheSharedMatchingThreads() throws Exception {
        Set<String> threads = ConcurrentHashMap.newKeySet();
        engine.addTradeListener(trade -> threads.add(Thread.currentThread().getName()));
        engine.start();

        for (String symbol : SYMBOLS) {
            await(engine.submit(limit(symbol, "s", Side.SELL, 1, 100)));
            await(engine.submit(limit(symbol, "b", Side.BUY, 1, 100)));
        }

        assertFalse(threads.isEmpty());
        threads.forEach(name -> assertTrue(name.startsWith("matcher-"), "trade on " + name));
        assertTrue(threads.size() <= engine.stats().matcherThreads(), "no more threads than the pool: " + threads);
        assertEquals(0, engine.book("AAPL").asks().size());
    }

    /**
     * The professor's concern: one thread per symbol does not scale. With 500
     * symbols and a pool of 4, every symbol still trades, on at most 4 threads.
     */
    @Test
    void manySymbolsShareAFixedNumberOfThreads() throws Exception {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            many.add("S" + i);
        }
        Set<String> threads = ConcurrentHashMap.newKeySet();
        Set<String> traded = ConcurrentHashMap.newKeySet();
        try (MatchingEngine big = new MatchingEngine(many, Duration.ofMillis(50), 5, System::currentTimeMillis, 4)) {
            big.addTradeListener(trade -> {
                threads.add(Thread.currentThread().getName());
                traded.add(trade.symbol());
            });
            big.start();
            List<CompletableFuture<MatchResult>> results = new ArrayList<>();
            for (String symbol : many) {
                results.add(big.submit(limit(symbol, "s", Side.SELL, 1, 100)));
                results.add(big.submit(limit(symbol, "b", Side.BUY, 1, 100)));
            }
            for (CompletableFuture<MatchResult> result : results) {
                await(result);
            }

            assertEquals(Set.copyOf(many), traded, "every symbol traded");
            assertTrue(threads.size() <= 4, "at most 4 matching threads: " + threads);
            MatchingEngine.Stats stats = big.stats();
            assertEquals(4, stats.matcherThreads());
            assertEquals(1_000, stats.totalHandled());
            assertEquals(0, stats.totalQueued());
        }
        long left = Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith("matcher-") && t.isAlive()).count();
        assertEquals(0, left, "the pool's threads end when the engine closes");
    }

    /**
     * The safety rule that replaces "one thread per symbol": a symbol is only
     * ever inside one thread at a time, and its orders run in arrival order,
     * even with 1 symbol per thread competing for a tiny pool under load.
     */
    @Test
    void aSymbolIsMatchedByOneThreadAtATimeInArrivalOrder() throws Exception {
        Map<String, java.util.concurrent.atomic.AtomicInteger> inside = new ConcurrentHashMap<>();
        SYMBOLS.forEach(s -> inside.put(s, new java.util.concurrent.atomic.AtomicInteger()));
        List<String> overlaps = new java.util.concurrent.CopyOnWriteArrayList<>();
        Map<String, List<Long>> completed = new ConcurrentHashMap<>();
        SYMBOLS.forEach(s -> completed.put(s, java.util.Collections.synchronizedList(new ArrayList<>())));
        try (MatchingEngine small = new MatchingEngine(SYMBOLS, Duration.ofMillis(50), 5, System::currentTimeMillis,
                2)) {
            small.addTradeListener(trade -> {
                if (inside.get(trade.symbol()).incrementAndGet() != 1) {
                    overlaps.add(trade.symbol());
                }
                Thread.onSpinWait();
                inside.get(trade.symbol()).decrementAndGet();
            });
            small.start();

            // One producer per symbol, so each symbol's arrival order is known.
            ExecutorService producers = Executors.newFixedThreadPool(SYMBOLS.size());
            List<Future<?>> work = new ArrayList<>();
            for (String symbol : SYMBOLS) {
                work.add(producers.submit(() -> {
                    List<CompletableFuture<MatchResult>> mine = new ArrayList<>();
                    for (int i = 0; i < 3_000; i++) {
                        Order order = i % 2 == 0 ? limit(symbol, "s", Side.SELL, 1, 100)
                                : market(symbol, "b", Side.BUY, 1);
                        long id = order.getOrderId();
                        mine.add(small.submit(order).whenComplete((r, e) -> completed.get(symbol).add(id)));
                    }
                    for (CompletableFuture<MatchResult> result : mine) {
                        result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    }
                    return null;
                }));
            }
            for (Future<?> f : work) {
                f.get(TIMEOUT_SECONDS * 3, TimeUnit.SECONDS);
            }
            producers.shutdown();
            for (String symbol : SYMBOLS) {
                assertEquals(0, small.book(symbol).bids().size(), symbol + ": every buy matched a sell");
                assertEquals(0, small.book(symbol).asks().size());
            }
        }

        assertTrue(overlaps.isEmpty(), "two threads were inside one book at once: " + overlaps);
        for (String symbol : SYMBOLS) {
            List<Long> ids = completed.get(symbol);
            assertEquals(3_000, ids.size());
            List<Long> sorted = new ArrayList<>(ids);
            sorted.sort(null);
            assertEquals(sorted, ids, symbol + " orders completed out of arrival order");
        }
    }

    /** A flooded symbol gives its thread back between batches, so a quiet one still gets matched. */
    @Test
    void aBusySymbolDoesNotStarveTheOthers() throws Exception {
        try (MatchingEngine one = new MatchingEngine(SYMBOLS, Duration.ofMillis(50), 5, System::currentTimeMillis,
                1)) {
            CountDownLatch release = new CountDownLatch(1);
            one.addTradeListener(trade -> {
                if (trade.symbol().equals("AAPL")) {
                    try {
                        release.await(); // hold the only thread while AAPL's flood queues up
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            one.start();
            one.submit(limit("AAPL", "s", Side.SELL, 1, 100));
            one.submit(limit("AAPL", "b", Side.BUY, 1, 100)); // trades, and blocks the thread
            List<CompletableFuture<MatchResult>> flood = new ArrayList<>();
            for (int i = 0; i < SymbolMatcher.BATCH * 20; i++) {
                flood.add(one.submit(limit("AAPL", "a", Side.BUY, 1, 50)));
            }
            CompletableFuture<MatchResult> quiet = one.submit(limit("MSFT", "q", Side.BUY, 1, 100));
            // Count the flood at the moment MSFT's order completes, on the matching thread itself.
            // Counting after await(quiet) would race: on a busy machine the only matching thread can
            // finish the rest of the flood before this test thread wakes up.
            AtomicLong floodDoneWhenQuietRan = new AtomicLong(-1);
            CompletableFuture<Void> counted = quiet.thenRun(() -> floodDoneWhenQuietRan.set(
                    flood.stream().filter(CompletableFuture::isDone).count()));
            release.countDown();

            await(counted);
            long floodDone = floodDoneWhenQuietRan.get();
            assertTrue(floodDone < flood.size(), "MSFT ran before AAPL's whole flood (" + floodDone + "/"
                    + flood.size() + " done)");
            for (CompletableFuture<MatchResult> f : flood) {
                await(f);
            }
        }
    }

    @Test
    void ordersAfterCloseFailInsteadOfHanging() throws Exception {
        engine.start();
        engine.close();
        assertThrows(MarketClosedException.class, () -> engine.submit(limit("AAPL", "a", Side.BUY, 1, 100)));
        assertEquals(0, engine.stats().totalQueued());
    }

    @Test
    void rejectsAnEmptyPool() {
        assertThrows(IllegalArgumentException.class,
                () -> new MatchingEngine(SYMBOLS, Duration.ofMillis(20), 5, System::currentTimeMillis, 0));
        assertEquals(1, MatchingEngine.defaultMatcherThreads(1), "never more threads than symbols");
    }

    @Test
    void cancelRemovesARestingOrder() throws Exception {
        engine.start();
        Order order = limit("MSFT", "alice", Side.BUY, 10, 30_000);
        await(engine.submit(order));

        assertEquals(order.getOrderId(), await(engine.cancel("MSFT", order.getOrderId())).orElseThrow().getOrderId());
        assertTrue(await(engine.cancel("MSFT", order.getOrderId())).isEmpty(), "second cancel finds nothing");
    }

    @Test
    void rejectsUnknownSymbols() {
        engine.start();
        assertThrows(InvalidOrderException.class, () -> engine.submit(limit("GOOG", "a", Side.BUY, 1, 100)));
        assertThrows(InvalidOrderException.class, () -> engine.cancel("GOOG", 1));
    }

    @Test
    void refusesOrdersWhenTheMarketIsClosed() throws Exception {
        assertThrows(MarketClosedException.class, () -> engine.submit(limit("AAPL", "a", Side.BUY, 1, 100)),
                "not started yet");
        engine.start();
        engine.close();
        assertFalse(engine.isOpen());
        assertThrows(MarketClosedException.class, () -> engine.submit(limit("AAPL", "a", Side.BUY, 1, 100)));
    }

    @Test
    void duplicateOrderIdFailsOnlyThatOrder() throws Exception {
        engine.start();
        await(engine.submit(new LimitOrder(99, "a", "AAPL", Side.BUY, 1, 100, 0)));

        CompletableFuture<MatchResult> duplicate = engine.submit(new LimitOrder(99, "b", "AAPL", Side.BUY, 1, 90, 0));

        ExecutionException error = assertThrows(ExecutionException.class,
                () -> duplicate.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertInstanceOf(InvalidOrderException.class, error.getCause());
        assertEquals(OrderStatus.RESTING, await(engine.submit(limit("AAPL", "c", Side.BUY, 1, 80))).status(),
                "matching thread is still alive");
    }

    @Test
    void aFailingListenerDoesNotStopMatching() throws Exception {
        engine.addTradeListener(trade -> {
            throw new IllegalStateException("broken listener");
        });
        ConcurrentLinkedQueue<Trade> trades = new ConcurrentLinkedQueue<>();
        engine.addTradeListener(trades::add);
        engine.start();

        await(engine.submit(limit("AAPL", "s", Side.SELL, 2, 100)));
        await(engine.submit(market("AAPL", "b", Side.BUY, 1)));
        await(engine.submit(market("AAPL", "b", Side.BUY, 1)));

        assertEquals(2, trades.size());
    }

    @Test
    void publishesQuotesAndBooksOnATimer() throws Exception {
        CountDownLatch gotQuote = new CountDownLatch(1);
        CountDownLatch gotBook = new CountDownLatch(1);
        Map<String, Quote> quotes = new ConcurrentHashMap<>();
        Map<String, BookSnapshot> books = new ConcurrentHashMap<>();
        engine.addQuoteListener(quote -> {
            quotes.put(quote.symbol(), quote);
            if (quote.symbol().equals("TSLA") && quote.bestBidCents() == 20_000) {
                gotQuote.countDown();
            }
        });
        engine.addBookListener(book -> {
            books.put(book.symbol(), book);
            if (book.symbol().equals("TSLA") && !book.bids().isEmpty()) {
                gotBook.countDown();
            }
        });
        engine.start();

        await(engine.submit(limit("TSLA", "a", Side.BUY, 5, 20_000)));

        assertTrue(gotQuote.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "quote published");
        assertTrue(gotBook.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "book published");
        assertEquals(Set.copyOf(SYMBOLS), quotes.keySet(), "every symbol is published");
        assertEquals(20_000, engine.quote("TSLA").bestBidCents());
    }

    @Test
    void quietSymbolsArePublishedOnlyOnTheHeartbeat() throws Exception {
        Map<String, java.util.concurrent.atomic.AtomicInteger> counts = new ConcurrentHashMap<>();
        engine.addQuoteListener(q -> counts.computeIfAbsent(q.symbol(),
                s -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet());
        engine.start();
        Thread.sleep(800); // about 40 publish intervals of 20 ms, with no orders at all

        int quiet = counts.get("AAPL").get();
        assertTrue(quiet >= 3, "still re-published as a heartbeat: " + quiet);
        assertTrue(quiet <= 25, "but not every interval (about 1 in " + MatchingEngine.HEARTBEAT_INTERVALS
                + "): " + quiet);
    }

    @Test
    void ordersQueuedBeforeCloseAreStillMatched() throws Exception {
        engine.start();
        List<CompletableFuture<MatchResult>> pending = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            pending.add(engine.submit(limit("AAPL", "a", Side.BUY, 1, 100)));
        }
        engine.close();

        for (CompletableFuture<MatchResult> result : pending) {
            assertEquals(OrderStatus.RESTING, result.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).status());
        }
    }

    /**
     * Eight threads fire random orders at three symbols at the same time. Every
     * trade must be heard exactly once, the books must never cross, and no order
     * may trade more shares than it has.
     */
    @Test
    void staysConsistentUnderConcurrentLoad() throws Exception {
        ConcurrentLinkedQueue<Trade> heard = new ConcurrentLinkedQueue<>();
        engine.addTradeListener(heard::add);
        engine.start();
        Map<Long, Order> orders = new ConcurrentHashMap<>();

        int threads = 8;
        int ordersPerThread = 2_000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<List<MatchResult>>> work = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            long seed = t;
            work.add(pool.submit(() -> {
                Random random = new Random(seed);
                List<CompletableFuture<MatchResult>> mine = new ArrayList<>();
                go.await();
                for (int i = 0; i < ordersPerThread; i++) {
                    String symbol = SYMBOLS.get(random.nextInt(SYMBOLS.size()));
                    Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
                    long quantity = 1 + random.nextInt(50);
                    Order order = random.nextInt(4) == 0
                            ? market(symbol, "t" + seed, side, quantity)
                            : limit(symbol, "t" + seed, side, quantity, 9_950 + random.nextInt(100));
                    orders.put(order.getOrderId(), order);
                    mine.add(engine.submit(order));
                }
                List<MatchResult> results = new ArrayList<>();
                for (CompletableFuture<MatchResult> future : mine) {
                    results.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
                }
                return results;
            }));
        }
        go.countDown();

        List<Trade> fromResults = new ArrayList<>();
        for (Future<List<MatchResult>> future : work) {
            for (MatchResult result : future.get(TIMEOUT_SECONDS * 3, TimeUnit.SECONDS)) {
                fromResults.addAll(result.trades());
            }
        }
        pool.shutdown();

        assertEquals(threads * ordersPerThread, orders.size());
        assertEquals(fromResults.size(), heard.size(), "every trade heard exactly once");
        Set<Long> tradeIds = new HashSet<>();
        Map<Long, Long> tradedPerOrder = new ConcurrentHashMap<>();
        for (Trade trade : heard) {
            assertTrue(tradeIds.add(trade.tradeId()), "duplicate trade id " + trade.tradeId());
            assertEquals(Side.BUY, orders.get(trade.buyOrderId()).getSide());
            assertEquals(Side.SELL, orders.get(trade.sellOrderId()).getSide());
            assertEquals(trade.symbol(), orders.get(trade.buyOrderId()).getSymbol());
            tradedPerOrder.merge(trade.buyOrderId(), trade.quantity(), Long::sum);
            tradedPerOrder.merge(trade.sellOrderId(), trade.quantity(), Long::sum);
        }
        tradedPerOrder.forEach((id, traded) -> assertTrue(traded <= orders.get(id).getQuantity(),
                "order " + id + " overfilled"));
        for (String symbol : SYMBOLS) {
            BookSnapshot book = engine.book(symbol);
            if (!book.bids().isEmpty() && !book.asks().isEmpty()) {
                assertTrue(book.bids().get(0).priceCents() < book.asks().get(0).priceCents(), symbol + " crossed");
            }
        }
    }

    // ---- helpers ----

    private Order limit(String symbol, String trader, Side side, long quantity, long priceCents) {
        return new LimitOrder(orderIds.incrementAndGet(), trader, symbol, side, quantity, priceCents,
                System.currentTimeMillis());
    }

    private Order market(String symbol, String trader, Side side, long quantity) {
        return new MarketOrder(orderIds.incrementAndGet(), trader, symbol, side, quantity, System.currentTimeMillis());
    }

    private static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }
}
