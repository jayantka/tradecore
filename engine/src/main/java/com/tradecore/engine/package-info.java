/**
 * Order books and price-time matching (owner: Pranav).
 *
 * <ul>
 *   <li>{@link com.tradecore.engine.OrderBook}: generic {@code OrderBook<T extends Order>}
 *       with a {@code TreeMap<Long, ArrayDeque<T>>} per side (keys are prices in cents).</li>
 *   <li>{@link com.tradecore.engine.SymbolMatcher}: one matching thread per symbol,
 *       fed by a {@code BlockingQueue} (producer-consumer).</li>
 *   <li>{@link com.tradecore.engine.MatchingEngine}: the server's entry point; routes
 *       orders to symbols, notifies trade listeners and publishes quotes and books on a
 *       {@code ScheduledExecutorService}.</li>
 * </ul>
 */
package com.tradecore.engine;
