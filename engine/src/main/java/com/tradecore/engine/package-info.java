/**
 * Order books and price-time matching (owner: Pranav).
 *
 * <p>Planned: generic {@code OrderBook<T extends Order>} with a
 * {@code TreeMap<Long, ArrayDeque<T>>} per side (keys are prices in cents),
 * and one matching thread per symbol fed by a {@code BlockingQueue}.
 */
package com.tradecore.engine;
