package com.tradecore.engine;

import com.tradecore.common.exception.MarketClosedException;
import com.tradecore.common.marketdata.TradeListener;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Trade;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One symbol's order book and its mailbox of commands (the actor pattern).
 *
 * <p>A symbol has no thread of its own. Any number of server threads
 * <em>produce</em> commands by adding them to the mailbox. The first command
 * that finds the symbol idle schedules a <em>drain</em> on the engine's shared
 * pool of matching threads; the drain handles up to {@link #BATCH} commands in
 * arrival order, then lets the symbol go, rescheduling itself at the back of the
 * pool's queue if more work arrived. So:
 *
 * <ul>
 *   <li><b>One at a time per symbol.</b> The {@code scheduled} flag lets only
 *       one drain exist per symbol, so only one thread is ever inside this
 *       {@link OrderBook}. The book needs no locks and two orders for the same
 *       symbol can never be matched at the same time.</li>
 *   <li><b>Arrival order.</b> The mailbox is a FIFO queue and is drained by one
 *       thread at a time, so a symbol's commands run in the order they arrived.</li>
 *   <li><b>Visibility.</b> Successive drains may run on different pool threads.
 *       Clearing the flag (a volatile write) at the end of one drain and setting
 *       it (a compare-and-set) before the next creates a happens-before edge, so
 *       each drain sees the book exactly as the previous one left it.</li>
 *   <li><b>Fairness.</b> A busy symbol gives its thread back after
 *       {@link #BATCH} commands, so it cannot starve symbols sharing the pool.</li>
 *   <li><b>Cost.</b> An idle symbol uses no thread at all: the number of
 *       threads depends on the pool size, not on how many symbols are listed.</li>
 * </ul>
 *
 * <p>After every command the drain publishes fresh immutable quote and book
 * snapshots through {@code volatile} fields, so the market data thread can read
 * them without locking the book.
 */
final class SymbolMatcher {

    private static final Logger LOG = LoggerFactory.getLogger(SymbolMatcher.class);
    /** Every trade goes to this logger so the server's log config can write an audit file. */
    private static final Logger AUDIT = LoggerFactory.getLogger("com.tradecore.audit.trades");

    /** Most commands one drain handles before giving its thread to another symbol. */
    static final int BATCH = 64;

    /** A unit of work for the symbol. */
    sealed interface Command permits Submit, Cancel, Stop {
    }

    record Submit(Order order, CompletableFuture<MatchResult> result) implements Command {
    }

    record Cancel(long orderId, CompletableFuture<Optional<Order>> result) implements Command {
    }

    /** Poison pill: commands queued before it still run; commands after it are refused. */
    record Stop() implements Command {
    }

    private final OrderBook<Order> book;
    private final TradeListener tradeSink;
    private final int depth;
    private final Executor workers;
    private final Queue<Command> inbox = new ConcurrentLinkedQueue<>();
    /** True while a drain is queued on or running in the pool. */
    private final AtomicBoolean scheduled = new AtomicBoolean();
    /** Commands waiting in the mailbox (ConcurrentLinkedQueue.size() walks the whole queue). */
    private final AtomicInteger queued = new AtomicInteger();
    /** Completes when the Stop command has run. */
    private final CompletableFuture<Void> stopped = new CompletableFuture<>();

    private volatile Quote latestQuote;
    private volatile BookSnapshot latestBook;
    /** Bumped whenever the snapshots change, so the publisher can skip symbols that did not. */
    private volatile long version;
    /** Commands handled so far, for the operator's status report. */
    private volatile long handled;

    /**
     * @param workers the shared matching pool; it must run each task once, on
     *                some thread, and may reject tasks once shut down
     */
    SymbolMatcher(OrderBook<Order> book, TradeListener tradeSink, int depth, Executor workers) {
        this.book = book;
        this.tradeSink = tradeSink;
        this.depth = depth;
        this.workers = workers;
        refreshSnapshots();
    }

    /** Called from any thread; never blocks. */
    void enqueue(Command command) {
        inbox.add(command);
        queued.incrementAndGet();
        schedule();
    }

    /**
     * Waits for a {@link Stop} enqueued earlier to run, after the commands queued before it.
     *
     * @return true if it ran within the timeout
     */
    boolean awaitStopped(long timeoutMillis) throws InterruptedException {
        try {
            stopped.get(timeoutMillis, TimeUnit.MILLISECONDS);
            return true;
        } catch (TimeoutException e) {
            return false;
        } catch (java.util.concurrent.ExecutionException e) {
            throw new IllegalStateException(e); // stopped is only ever completed normally
        }
    }

    String symbol() {
        return book.symbol();
    }

    Quote latestQuote() {
        return latestQuote;
    }

    BookSnapshot latestBook() {
        return latestBook;
    }

    long version() {
        return version;
    }

    int queued() {
        return queued.get();
    }

    long handled() {
        return handled;
    }

    // ---- scheduling ----

    /** Hands the symbol to the pool unless a drain is already queued or running. */
    private void schedule() {
        if (!scheduled.compareAndSet(false, true)) {
            return; // the current drain will see the new command
        }
        try {
            workers.execute(this::drain);
        } catch (RejectedExecutionException e) {
            // The pool is shut down: nobody will ever drain this mailbox, so refuse what is in it.
            scheduled.set(false);
            rejectQueued();
        }
    }

    /** Runs on a pool thread; only one drain per symbol exists at a time. */
    private void drain() {
        try {
            for (int i = 0; i < BATCH; i++) {
                Command command = inbox.poll();
                if (command == null) {
                    break;
                }
                queued.decrementAndGet();
                run(command);
            }
        } finally {
            scheduled.set(false);
            // A command may have arrived after the last poll but before the flag was cleared;
            // its producer saw the flag still set and did not schedule, so this drain must.
            if (!inbox.isEmpty()) {
                schedule();
            }
        }
    }

    private void run(Command command) {
        if (stopped.isDone()) {
            reject(command);
            return;
        }
        // Counted before the command's future completes, so anyone who has seen the result
        // also sees it in stats(). Only the one draining thread writes it.
        handled++;
        try {
            switch (command) {
                case Submit submit -> handleSubmit(submit);
                case Cancel cancel -> {
                    Optional<Order> removed = book.cancel(cancel.orderId());
                    refreshSnapshots();
                    cancel.result().complete(removed);
                }
                case Stop stop -> {
                    stopped.complete(null);
                    LOG.debug("Matcher for {} stopped", book.symbol());
                }
            }
        } catch (RuntimeException e) {
            // A bug in one command must not leave the symbol stuck or kill the pool thread.
            LOG.error("Matcher for {} failed on {}", book.symbol(), command, e);
            fail(command, e);
        }
    }

    private void handleSubmit(Submit submit) {
        MatchResult result;
        try {
            result = book.match(submit.order());
        } catch (Exception e) {
            // InvalidOrderException, or a bug: fail this order only, keep the symbol alive.
            submit.result().completeExceptionally(e);
            return;
        }
        for (Trade trade : result.trades()) {
            AUDIT.info("TRADE #{} {} {} @ {} buy #{} ({}) sell #{} ({})", trade.tradeId(), trade.symbol(),
                    trade.quantity(), trade.priceCents(), trade.buyOrderId(), trade.buyerId(),
                    trade.sellOrderId(), trade.sellerId());
            tradeSink.onTrade(trade);
        }
        // Publish the new book before completing the future, so whoever waits on it
        // and then reads quote() or book() never sees the book from before this order.
        refreshSnapshots();
        submit.result().complete(result);
    }

    private void refreshSnapshots() {
        latestQuote = book.quote();
        latestBook = book.snapshot(depth);
        version++; // only the one draining thread (or the constructor) writes it
    }

    // ---- refusing work after shutdown ----

    private void rejectQueued() {
        Command command;
        while ((command = inbox.poll()) != null) {
            queued.decrementAndGet();
            reject(command);
        }
    }

    /** Commands that raced with shutdown get a clear error instead of hanging forever. */
    private void reject(Command command) {
        if (command instanceof Stop) {
            stopped.complete(null);
        } else {
            fail(command, new MarketClosedException("market closed"));
        }
    }

    private static void fail(Command command, Throwable error) {
        switch (command) {
            case Submit submit -> submit.result().completeExceptionally(error);
            case Cancel cancel -> cancel.result().completeExceptionally(error);
            case Stop stop -> { }
        }
    }
}
