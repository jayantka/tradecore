package com.tradecore.engine;

import com.tradecore.common.exception.MarketClosedException;
import com.tradecore.common.marketdata.TradeListener;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Trade;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The matching thread for one symbol (producer-consumer).
 *
 * <p>Any number of server threads <em>produce</em> commands by putting them on
 * a {@link BlockingQueue}; this one thread <em>consumes</em> them in arrival
 * order. Because only this thread ever touches the {@link OrderBook}, the book
 * needs no locks and two orders can never be matched at the same time.
 *
 * <p>After every command the thread publishes fresh immutable quote and book
 * snapshots through {@code volatile} fields, so the market data thread can read
 * them without locking the book.
 */
final class SymbolMatcher {

    private static final Logger LOG = LoggerFactory.getLogger(SymbolMatcher.class);
    /** Every trade goes to this logger so the server's log config can write an audit file. */
    private static final Logger AUDIT = LoggerFactory.getLogger("com.tradecore.audit.trades");

    /** A unit of work for the matching thread. */
    sealed interface Command permits Submit, Cancel, Stop {
    }

    record Submit(Order order, CompletableFuture<MatchResult> result) implements Command {
    }

    record Cancel(long orderId, CompletableFuture<Optional<Order>> result) implements Command {
    }

    /** Poison pill: commands queued before it still run, then the thread exits. */
    record Stop() implements Command {
    }

    private final OrderBook<Order> book;
    private final TradeListener tradeSink;
    private final int depth;
    private final BlockingQueue<Command> inbox = new LinkedBlockingQueue<>();
    private final Thread thread;

    private volatile Quote latestQuote;
    private volatile BookSnapshot latestBook;
    /** Bumped whenever the snapshots change, so the publisher can skip symbols that did not. */
    private volatile long version;

    SymbolMatcher(OrderBook<Order> book, TradeListener tradeSink, int depth) {
        this.book = book;
        this.tradeSink = tradeSink;
        this.depth = depth;
        this.thread = new Thread(this::run, "matcher-" + book.symbol());
        this.thread.setDaemon(true);
        refreshSnapshots();
    }

    void start() {
        thread.start();
    }

    /** Called from any thread. */
    void enqueue(Command command) {
        inbox.add(command); // unbounded queue: never blocks, never fails
    }

    /** Asks the thread to finish queued work and exit, then waits for it. */
    void stop(long timeoutMillis) throws InterruptedException {
        enqueue(new Stop());
        thread.join(timeoutMillis);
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

    // ---- matching thread ----

    private void run() {
        LOG.info("Matching thread for {} started", book.symbol());
        try {
            while (true) {
                Command command = inbox.take();
                if (command instanceof Stop) {
                    break;
                }
                handle(command);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            rejectLeftovers();
            LOG.info("Matching thread for {} stopped", book.symbol());
        }
    }

    private void handle(Command command) {
        switch (command) {
            case Submit submit -> handleSubmit(submit);
            case Cancel cancel -> {
                Optional<Order> removed = book.cancel(cancel.orderId());
                refreshSnapshots();
                cancel.result().complete(removed);
            }
            case Stop stop -> throw new IllegalStateException("Stop is handled by run()");
        }
    }

    private void handleSubmit(Submit submit) {
        MatchResult result;
        try {
            result = book.match(submit.order());
        } catch (Exception e) {
            // InvalidOrderException, or a bug: fail this order only, keep the thread alive.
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
        version++; // only the matching thread writes it
    }

    long version() {
        return version;
    }

    /** Commands that raced with shutdown get a clear error instead of hanging forever. */
    private void rejectLeftovers() {
        List<Command> leftovers = new ArrayList<>();
        inbox.drainTo(leftovers);
        MarketClosedException closed = new MarketClosedException("market closed");
        for (Command command : leftovers) {
            if (command instanceof Submit submit) {
                submit.result().completeExceptionally(closed);
            } else if (command instanceof Cancel cancel) {
                cancel.result().completeExceptionally(closed);
            }
        }
    }
}
