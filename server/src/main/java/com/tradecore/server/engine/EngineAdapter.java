package com.tradecore.server.engine;

import com.tradecore.common.exception.TradeCoreException;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Trade;
import com.tradecore.engine.MatchResult;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Connects the engine module's {@link com.tradecore.engine.MatchingEngine} to
 * the server's {@link MatchingEngine} interface.
 *
 * <ul>
 *   <li><b>When an order is finished.</b> The engine reports trades and each
 *       submit's result, but not when a resting order later fills completely.
 *       The adapter tracks every order's unfilled quantity from the trades and
 *       reports {@code FILLED} at the trade that brings it to zero, after that
 *       trade, so the order's held funds are released only once it is done.</li>
 *   <li><b>Market order leftovers.</b> {@link MatchResult#cancelledQuantity()}
 *       above zero means no liquidity for the rest: reported as {@code EXPIRED}.</li>
 *   <li><b>Cancels.</b> The engine returns the removed order, or nothing if it
 *       was not resting: reported as {@code CANCELLED} or a refused cancel.</li>
 *   <li><b>Trade ids.</b> The engine numbers trades from 1 every time it starts;
 *       the adapter shifts them to continue after the ids already in the
 *       database, so a restart never reuses one.</li>
 * </ul>
 *
 * <p>Trades arrive on the symbol's matching thread, in order, so the trade
 * that fills an order is always reported before that order is closed.
 */
public final class EngineAdapter implements MatchingEngine {

    private static final Logger LOG = LoggerFactory.getLogger(EngineAdapter.class);

    private final com.tradecore.engine.MatchingEngine engine;
    private final EngineListener listener;
    private final long tradeIdOffset;
    /** Orders handed to the engine and not closed yet. Removing one is the "close once" guard. */
    private final Map<Long, Order> working = new ConcurrentHashMap<>();
    /** Unfilled quantity of each working order, counted down from the trades. */
    private final Map<Long, Long> unfilled = new ConcurrentHashMap<>();

    /** Starts an engine for the symbols; matches {@link MatchingEngine.Factory}. */
    public EngineAdapter(EngineListener listener, List<String> symbols, long nextTradeId) {
        this(new com.tradecore.engine.MatchingEngine(symbols), listener, nextTradeId);
    }

    /**
     * Starts an engine whose shared matching pool has {@code matcherThreads}
     * threads, or one per CPU core if it is 0.
     */
    public EngineAdapter(EngineListener listener, List<String> symbols, long nextTradeId, int matcherThreads) {
        this(new com.tradecore.engine.MatchingEngine(symbols, matcherThreads > 0 ? matcherThreads
                : com.tradecore.engine.MatchingEngine.defaultMatcherThreads(symbols.size())), listener, nextTradeId);
    }

    EngineAdapter(com.tradecore.engine.MatchingEngine engine, EngineListener listener, long nextTradeId) {
        this.engine = engine;
        this.listener = listener;
        this.tradeIdOffset = nextTradeId - 1;
        engine.addTradeListener(this::onEngineTrade);
        engine.addQuoteListener(listener::onQuote);
        engine.addBookListener(listener::onBook);
        engine.start();
    }

    @Override
    public void submit(Order order) {
        long orderId = order.getOrderId();
        unfilled.put(orderId, order.getQuantity());
        working.put(orderId, order);
        CompletableFuture<MatchResult> result;
        try {
            result = engine.submit(order);
        } catch (TradeCoreException e) {
            LOG.warn("Engine refused order {}: {}", orderId, e.getMessage());
            close(orderId, EngineListener.CloseReason.EXPIRED);
            return;
        }
        result.whenComplete((match, error) -> {
            if (error != null) {
                LOG.warn("Engine failed order {}: {}", orderId, error.toString());
                close(orderId, EngineListener.CloseReason.EXPIRED);
            } else if (match.cancelledQuantity() > 0) {
                close(orderId, EngineListener.CloseReason.EXPIRED);
            }
        });
    }

    @Override
    public void cancel(String traderId, String symbol, long orderId) {
        try {
            engine.cancel(symbol, orderId).whenComplete((removed, error) -> {
                if (error == null && removed.isPresent()) {
                    close(orderId, EngineListener.CloseReason.CANCELLED);
                } else {
                    listener.onCancelRejected(traderId, orderId,
                            error == null ? "order is not open" : error.getMessage());
                }
            });
        } catch (TradeCoreException e) {
            listener.onCancelRejected(traderId, orderId, e.getMessage());
        }
    }

    /** Pool size, queued and handled orders, and the busiest symbols. */
    @Override
    public String status() {
        com.tradecore.engine.MatchingEngine.Stats stats = engine.stats();
        String busiest = stats.symbols().stream()
                .filter(s -> s.handled() > 0)
                .sorted(Comparator.comparingLong(com.tradecore.engine.MatchingEngine.SymbolStats::handled).reversed())
                .limit(3)
                .map(s -> s.symbol() + " " + s.handled() + (s.queued() > 0 ? " (" + s.queued() + " queued)" : ""))
                .collect(Collectors.joining(", "));
        return String.format("matching: %d shared threads for %d symbols; %d orders queued, %d handled%s",
                stats.matcherThreads(), stats.symbols().size(), stats.totalQueued(), stats.totalHandled(),
                busiest.isEmpty() ? "" : "\nbusiest: " + busiest);
    }

    @Override
    public boolean isAvailable() {
        return engine.isOpen();
    }

    @Override
    public void close() {
        engine.close();
    }

    /** On the symbol's matching thread. */
    private void onEngineTrade(Trade trade) {
        listener.onTrade(new Trade(trade.tradeId() + tradeIdOffset, trade.symbol(), trade.buyOrderId(),
                trade.sellOrderId(), trade.buyerId(), trade.sellerId(), trade.priceCents(), trade.quantity(),
                trade.timestampMillis()));
        countFill(trade.buyOrderId(), trade.quantity());
        countFill(trade.sellOrderId(), trade.quantity());
    }

    private void countFill(long orderId, long quantity) {
        Long left = unfilled.computeIfPresent(orderId, (id, before) -> before - quantity);
        if (left != null && left <= 0) {
            close(orderId, EngineListener.CloseReason.FILLED);
        }
    }

    private void close(long orderId, EngineListener.CloseReason reason) {
        Order order = working.remove(orderId);
        if (order == null) {
            return; // already closed
        }
        unfilled.remove(orderId);
        listener.onOrderClosed(order, reason);
    }
}
