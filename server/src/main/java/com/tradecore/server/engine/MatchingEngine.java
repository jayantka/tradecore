package com.tradecore.server.engine;

import com.tradecore.common.model.Order;
import java.util.List;

/**
 * The server's view of the matching engine (the engine module, owned by
 * Pranav). The server only accepts, checks and settles orders; the engine
 * owns the books, matching and its own threads. {@link EngineAdapter}
 * connects the engine module to this interface; tests use a fake.
 *
 * <p>Both calls return at once; results arrive on the {@link EngineListener}.
 */
public interface MatchingEngine extends AutoCloseable {

    /** Creates an engine that reports to {@code listener}. */
    @FunctionalInterface
    interface Factory {
        /**
         * @param symbols     the listed symbols, one book each
         * @param nextTradeId the first trade id to use; ids below it are already in the database
         */
        MatchingEngine create(EngineListener listener, List<String> symbols, long nextTradeId);
    }

    /** Hands over an order that passed every check and is already acknowledged. */
    void submit(Order order);

    /** Asks to cancel the rest of an order; answered by onOrderClosed(CANCELLED) or onCancelRejected. */
    void cancel(String traderId, String symbol, long orderId);

    /** A line or two on the engine's threads and load, for the operator's {@code status} command. */
    default String status() {
        return "";
    }

    /** False while no engine is connected; the server then refuses orders. */
    default boolean isAvailable() {
        return true;
    }

    @Override
    void close();
}
