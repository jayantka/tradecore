package com.tradecore.server.db;

import com.tradecore.common.model.LimitOrder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Decides, at start-up, what happens to orders the database still shows as
 * open. The engine's books live in memory, so after a stop or crash they are
 * empty while the database (and the traders) still expect those orders to be
 * working.
 *
 * <ul>
 *   <li>A <b>limit order</b> with shares left goes back on the book for its
 *       remaining quantity, in arrival order, so it keeps its time priority.</li>
 *   <li>A <b>market order</b> never rests; one still open was cut off mid-match
 *       and is expired.</li>
 *   <li>An order for a symbol no longer listed is expired.</li>
 * </ul>
 *
 * <p>Pure logic with no database access, so it is easy to test.
 */
public final class OrderRecovery {

    /**
     * @param restore orders to put back on the book, oldest first; each one's
     *                quantity is what was still unfilled
     * @param expire  ids to mark expired
     */
    public record Plan(List<LimitOrder> restore, List<Long> expire) {
        public Plan {
            restore = List.copyOf(restore);
            expire = List.copyOf(expire);
        }
    }

    private OrderRecovery() {
    }

    /** @param open the open orders, in arrival order (as {@link OrderDao#findOpen} returns them) */
    public static Plan plan(List<OrderRecord> open, Collection<String> listedSymbols) {
        List<LimitOrder> restore = new ArrayList<>();
        List<Long> expire = new ArrayList<>();
        for (OrderRecord record : open) {
            long remaining = record.quantity() - record.filledQuantity();
            boolean restorable = record.type() == OrderRecord.Type.LIMIT
                    && remaining > 0
                    && record.limitPriceCents() > 0
                    && listedSymbols.contains(record.symbol());
            if (restorable) {
                // Rebuilt for the unfilled part only: the engine accepts only fresh orders, and the
                // database keeps counting fills against the original quantity.
                restore.add(new LimitOrder(record.orderId(), record.traderId(), record.symbol(), record.side(),
                        remaining, record.limitPriceCents(), record.timestampMillis()));
            } else {
                expire.add(record.orderId());
            }
        }
        return new Plan(restore, expire);
    }
}
