package com.tradecore.server;

import com.tradecore.common.model.Order;
import com.tradecore.server.engine.EngineListener;
import com.tradecore.server.engine.MatchingEngine;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Test double for the matching engine: it does no matching. It records what
 * the server hands it, and the test plays the engine's part through
 * {@link #listener}.
 */
final class FakeEngine implements MatchingEngine {

    record Cancel(String traderId, String symbol, long orderId) {
    }

    final EngineListener listener;
    final List<String> symbols;
    final long nextTradeId;
    final BlockingQueue<Order> submitted = new LinkedBlockingQueue<>();
    final BlockingQueue<Cancel> cancels = new LinkedBlockingQueue<>();

    FakeEngine(EngineListener listener, List<String> symbols, long nextTradeId) {
        this.listener = listener;
        this.symbols = symbols;
        this.nextTradeId = nextTradeId;
    }

    @Override
    public void submit(Order order) {
        submitted.add(order);
    }

    @Override
    public void cancel(String traderId, String symbol, long orderId) {
        cancels.add(new Cancel(traderId, symbol, orderId));
    }

    Order nextSubmitted() throws InterruptedException {
        Order order = submitted.poll(5, TimeUnit.SECONDS);
        if (order == null) {
            throw new AssertionError("engine got no order");
        }
        return order;
    }

    @Override
    public void close() {
    }
}
