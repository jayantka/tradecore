package com.tradecore.server.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SettlementServiceTest {

    @TempDir
    Path dir;

    private Database db;
    private SettlementService settlement;

    @BeforeEach
    void open() throws SQLException {
        db = Database.open(dir.resolve("settle.db"));
        settlement = new SettlementService(db);
        settlement.createTrader(new TraderRecord("alice", null, null, null, 10_000_00, 0), Map.of()).join();
        settlement.createTrader(new TraderRecord("bob", null, null, null, 0, 0), Map.of("AAPL", 100L)).join();
    }

    @AfterEach
    void close() {
        settlement.close();
    }

    @Test
    void tradeMovesCashAndSharesTogether() throws SQLException {
        settlement.recordOrder(OrderRecord.accepted(new LimitOrder(1, "alice", "AAPL", Side.BUY, 30, 150_00, 0), null));
        settlement.recordOrder(OrderRecord.accepted(new LimitOrder(2, "bob", "AAPL", Side.SELL, 30, 150_00, 0), null));
        settlement.settle(new Trade(1, "AAPL", 1, 2, "alice", "bob", 150_00, 30, 10)).join();

        assertEquals(10_000_00 - 4_500_00, cash("alice"));
        assertEquals(4_500_00, cash("bob"));
        assertEquals(30, shares("alice"));
        assertEquals(70, shares("bob"));
        assertEquals(OrderRecord.Status.FILLED, db.read(c -> new OrderDao().findById(c, 1L)).orElseThrow().status());
    }

    @Test
    void failedSettlementRollsBackEverything() throws SQLException {
        // Bob only has 100 shares, so the seller side fails after the buyer side already ran.
        CompletionException failure = assertThrows(CompletionException.class,
                () -> settlement.settle(new Trade(1, "AAPL", 1, 2, "alice", "bob", 1_00, 101, 10)).join());
        assertTrue(failure.getCause() instanceof SQLException);

        assertEquals(10_000_00, cash("alice"), "buyer cash untouched");
        assertEquals(0, cash("bob"));
        assertEquals(0, shares("alice"));
        assertEquals(100, shares("bob"));
        assertEquals(0, db.read(c -> new TradeDao().findAll(c)).size(), "no trade row");
    }

    @Test
    void writesKeepTheirOrder() throws SQLException {
        for (int i = 1; i <= 50; i++) {
            settlement.settle(new Trade(i, "AAPL", 0, 0, "alice", "bob", 1_00, 2, i));
        }
        settlement.flush();
        assertEquals(100, shares("alice"));
        assertEquals(0, shares("bob"));
        assertEquals(50L, (long) db.read(c -> new TradeDao().maxTradeId(c)));
    }

    private long cash(String trader) throws SQLException {
        return db.read(c -> new TraderDao().findById(c, trader)).orElseThrow().cashCents();
    }

    private long shares(String trader) throws SQLException {
        return db.read(c -> new HoldingDao().findById(c, new Holding.Key(trader, "AAPL")))
                .map(Holding::quantity).orElse(0L);
    }
}
