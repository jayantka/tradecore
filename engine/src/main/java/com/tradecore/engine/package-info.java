/**
 * Order books and price-time matching (owner: Pranav).
 *
 * <ul>
 *   <li>{@link com.tradecore.engine.OrderBook}: generic {@code OrderBook<T extends Order>}
 *       with a {@code TreeMap<Long, ArrayDeque<T>>} per side (keys are prices in cents).</li>
 *   <li>{@link com.tradecore.engine.SymbolMatcher}: one symbol's book and mailbox
 *       (an actor). A shared, fixed pool of matching threads drains whichever
 *       mailboxes have work, one thread per symbol at a time.</li>
 *   <li>{@link com.tradecore.engine.MatchingEngine}: the server's entry point; routes
 *       orders to symbols, notifies trade listeners and publishes quotes and books on a
 *       {@code ScheduledExecutorService}.</li>
 * </ul>
 */
package com.tradecore.engine;
