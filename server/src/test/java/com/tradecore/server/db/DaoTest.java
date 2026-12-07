package com.tradecore.server.db;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DaoTest {

    @TempDir
    Path dir;

    private Database db;
    private final TraderDao traders = new TraderDao();
    private final HoldingDao holdings = new HoldingDao();
    private final OrderDao orders = new OrderDao();
    private final TradeDao trades = new TradeDao();

    @BeforeEach
    void open() throws SQLException {
        db = Database.open(dir.resolve("test.db"));
        db.inTransaction(c -> {
            traders.insert(c, new TraderRecord("alice", new byte[] {1}, new byte[] {2}, null, 1_000_00, 1));
            traders.insert(c, new TraderRecord("bob", null, null, null, 500_00, 2));
            return null;
        });
    }

    @Test
    void tradersRoundTrip() throws SQLException {
        TraderRecord alice = db.read(c -> traders.findById(c, "alice")).orElseThrow();
        assertEquals(1_000_00, alice.cashCents());
        assertArrayEquals(new byte[] {1}, alice.passwordSalt());
        assertFalse(db.read(c -> traders.findById(c, "nobody")).isPresent());

        db.inTransaction(c -> traders.update(c, alice.withPublicKey(new byte[] {9, 9})));
        assertArrayEquals(new byte[] {9, 9}, db.read(c -> traders.findById(c, "alice")).orElseThrow().publicKey());
        assertEquals(2, db.read(traders::findAll).size());
    }

    @Test
    void cashCannotGoNegative() {
        assertThrows(SQLException.class, () -> db.inTransaction(c -> {
            traders.addCash(c, "bob", -500_01);
            return null;
        }));
    }

    @Test
    void holdingsUpsertAndRejectNegative() throws SQLException {
        db.inTransaction(c -> {
            holdings.addShares(c, "alice", "AAPL", 10);
            holdings.addShares(c, "alice", "AAPL", 5);
            return null;
        });
        assertEquals(15, db.read(c -> holdings.findById(c, new Holding.Key("alice", "AAPL"))).orElseThrow().quantity());
        assertThrows(SQLException.class, () -> db.inTransaction(c -> {
            holdings.addShares(c, "alice", "AAPL", -16);
            return null;
        }));
        boolean deleted = db.inTransaction(c -> holdings.delete(c, new Holding.Key("alice", "AAPL")));
        assertTrue(deleted);
    }

    @Test
    void ordersTrackFillsAndStatus() throws SQLException {
        OrderRecord limit = OrderRecord.accepted(new LimitOrder(7, "alice", "AAPL", Side.BUY, 10, 150_00, 5),
                new byte[] {3});
        OrderRecord market = OrderRecord.accepted(new MarketOrder(8, "bob", "AAPL", Side.SELL, 4, 6), null);
        db.inTransaction(c -> {
            orders.insert(c, limit);
            orders.insert(c, market);
            orders.addFill(c, 7, 4);
            orders.addFill(c, 8, 4);
            return null;
        });
        OrderRecord seven = db.read(c -> orders.findById(c, 7L)).orElseThrow();
        assertEquals(OrderRecord.Status.OPEN, seven.status());
        assertEquals(4, seven.filledQuantity());
        assertEquals(150_00, seven.limitPriceCents());
        assertEquals(OrderRecord.Status.FILLED, db.read(c -> orders.findById(c, 8L)).orElseThrow().status());

        boolean cancelledOpen = db.inTransaction(c -> orders.close(c, 7, OrderRecord.Status.CANCELLED));
        boolean cancelledFilled = db.inTransaction(c -> orders.close(c, 8, OrderRecord.Status.CANCELLED));
        assertTrue(cancelledOpen);
        assertFalse(cancelledFilled, "filled is final");
        assertEquals(List.of(), db.read(orders::findOpen));
        assertEquals(List.of(7L, 8L), db.read(orders::findAllIds));
    }

    @Test
    void tradesAreStoredAndListedNewestFirst() throws SQLException {
        db.inTransaction(c -> {
            trades.insert(c, new Trade(1, "AAPL", 7, 8, "alice", "bob", 150_00, 4, 100));
            trades.insert(c, new Trade(2, "AAPL", 7, 9, "alice", "bob", 151_00, 1, 200));
            trades.insert(c, new Trade(3, "MSFT", 10, 11, "bob", "alice", 400_00, 1, 300));
            return null;
        });
        List<Trade> recent = db.read(c -> trades.findRecent(c, "AAPL", 10));
        assertEquals(List.of(2L, 1L), recent.stream().map(Trade::tradeId).toList());
        assertEquals(3, db.read(trades::maxTradeId));
        assertThrows(UnsupportedOperationException.class, () -> db.inTransaction(c -> trades.update(c, recent.get(0))));
    }
}
