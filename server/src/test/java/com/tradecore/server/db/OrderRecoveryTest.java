package com.tradecore.server.db;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Side;
import java.util.List;
import org.junit.jupiter.api.Test;

class OrderRecoveryTest {

    private static final List<String> LISTED = List.of("AAPL", "MSFT");

    @Test
    void limitOrdersComeBackForTheirUnfilledQuantityInArrivalOrder() {
        OrderRecovery.Plan plan = OrderRecovery.plan(List.of(
                limit(7, "AAPL", 100, 40),
                limit(3, "AAPL", 10, 0),
                limit(9, "MSFT", 5, 0)), LISTED);

        assertEquals(List.of(7L, 3L, 9L), plan.restore().stream().map(LimitOrder::getOrderId).toList(),
                "the database's arrival order, not order ids");
        LimitOrder first = plan.restore().get(0);
        assertEquals(60, first.getQuantity(), "100 ordered, 40 already filled");
        assertEquals(0, first.getFilledQuantity(), "fresh for the engine");
        assertEquals(234_00, first.getLimitPriceCents());
        assertEquals(List.of(), plan.expire());
    }

    @Test
    void marketOrdersUnlistedSymbolsAndFullyFilledRowsExpire() {
        OrderRecord market = new OrderRecord(1, "bob", "AAPL", Side.BUY, OrderRecord.Type.MARKET, 5, 0, 1, null,
                OrderRecord.Status.OPEN, 0);
        OrderRecovery.Plan plan = OrderRecovery.plan(List.of(
                market,
                limit(2, "DELISTED", 10, 0),
                limit(3, "AAPL", 10, 10),
                limit(4, "AAPL", 10, 3)), LISTED);

        assertEquals(List.of(1L, 2L, 3L), plan.expire());
        assertEquals(List.of(4L), plan.restore().stream().map(LimitOrder::getOrderId).toList());
    }

    private static OrderRecord limit(long id, String symbol, long quantity, long filled) {
        return new OrderRecord(id, "alice", symbol, Side.SELL, OrderRecord.Type.LIMIT, quantity, 234_00, id, null,
                OrderRecord.Status.OPEN, filled);
    }
}
