package com.tradecore.server.engine;

import com.tradecore.common.model.Order;

/**
 * An engine that is never available: traders can log in and every order is
 * refused with a clear reason. Useful for running the server without matching.
 */
public final class OfflineEngine implements MatchingEngine {

    @Override
    public void submit(Order order) {
        throw new IllegalStateException("matching engine not connected");
    }

    @Override
    public void cancel(String traderId, String symbol, long orderId) {
        throw new IllegalStateException("matching engine not connected");
    }

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public void close() {
    }
}
