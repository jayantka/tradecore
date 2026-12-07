package com.tradecore.web.market;

import com.tradecore.web.market.DatabaseConfig.DatabaseLocation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Read-only queries on the exchange's database: trades, last prices, and each
 * trader's balances and trading totals. Every method returns empty results,
 * never an error, while the database is missing or busy, so the dashboard keeps
 * working with whatever is available.
 */
@Repository
public class TradeStore {

    private static final Logger LOG = LoggerFactory.getLogger(TradeStore.class);
    private static final int MAX_CANDLE_TRADES = 50_000;

    /** One settled trade. */
    public record TradeRow(long tradeId, String symbol, String buyerId, String sellerId, long priceCents,
            long quantity, long timestampMillis) {
    }

    /** One trader's buys or sells of one symbol, summed. */
    public record FlowRow(String traderId, String symbol, long quantity, long notionalCents, long trades) {
    }

    /** A trader's balances as the exchange holds them now. */
    public record AccountRow(String traderId, long cashCents, Map<String, Long> shares) {
    }

    private final JdbcTemplate jdbc;
    private final DatabaseLocation location;
    private volatile boolean warned;

    public TradeStore(JdbcTemplate jdbc, DatabaseLocation location) {
        this.jdbc = jdbc;
        this.location = location;
    }

    public boolean available() {
        return location.exists();
    }

    public String path() {
        return location.path().toString();
    }

    /** Most recent trades first; {@code symbol} may be null for all symbols. */
    public List<TradeRow> recentTrades(String symbol, int limit) {
        String sql = "SELECT trade_id, symbol, buyer_id, seller_id, price_cents, quantity, timestamp_millis "
                + "FROM trades " + (symbol == null ? "" : "WHERE symbol = ? ") + "ORDER BY trade_id DESC LIMIT ?";
        Object[] args = symbol == null ? new Object[] {limit} : new Object[] {symbol, limit};
        return query(() -> jdbc.query(sql, (rs, i) -> new TradeRow(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getLong(5), rs.getLong(6), rs.getLong(7)), args));
    }

    /** A symbol's trades since a time, oldest first (capped, keeping the newest). */
    public List<TradeRow> tradesSince(String symbol, long sinceMillis) {
        String sql = "SELECT * FROM (SELECT trade_id, symbol, buyer_id, seller_id, price_cents, quantity, "
                + "timestamp_millis FROM trades WHERE symbol = ? AND timestamp_millis >= ? "
                + "ORDER BY trade_id DESC LIMIT ?) ORDER BY trade_id";
        return query(() -> jdbc.query(sql, (rs, i) -> new TradeRow(rs.getLong(1), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getLong(5), rs.getLong(6), rs.getLong(7)), symbol, sinceMillis,
                MAX_CANDLE_TRADES));
    }

    /** Each symbol's last trade price. */
    public Map<String, Long> lastPrices() {
        return prices("SELECT symbol, price_cents FROM trades "
                + "WHERE trade_id IN (SELECT MAX(trade_id) FROM trades GROUP BY symbol)");
    }

    /** Each symbol's first trade price: the "open" that daily change is measured from. */
    public Map<String, Long> openPrices() {
        return prices("SELECT symbol, price_cents FROM trades "
                + "WHERE trade_id IN (SELECT MIN(trade_id) FROM trades GROUP BY symbol)");
    }

    /** Buys per trader and symbol. */
    public List<FlowRow> buys() {
        return flows("buyer_id");
    }

    /** Sells per trader and symbol. */
    public List<FlowRow> sells() {
        return flows("seller_id");
    }

    /** Every trader's cash and shares. */
    public List<AccountRow> accounts() {
        Map<String, Map<String, Long>> shares = new HashMap<>();
        query(() -> {
            jdbc.query("SELECT trader_id, symbol, quantity FROM holdings", rs -> {
                shares.computeIfAbsent(rs.getString(1), k -> new HashMap<>()).put(rs.getString(2), rs.getLong(3));
            });
            return List.of();
        });
        return query(() -> jdbc.query("SELECT trader_id, cash_cents FROM traders", (rs, i) -> new AccountRow(
                rs.getString(1), rs.getLong(2), Map.copyOf(shares.getOrDefault(rs.getString(1), Map.of())))));
    }

    private List<FlowRow> flows(String partyColumn) {
        // partyColumn is one of two constants above, never user input.
        String sql = "SELECT " + partyColumn + ", symbol, SUM(quantity), SUM(price_cents * quantity), COUNT(*) "
                + "FROM trades GROUP BY " + partyColumn + ", symbol";
        return query(() -> jdbc.query(sql, (rs, i) -> new FlowRow(rs.getString(1), rs.getString(2), rs.getLong(3),
                rs.getLong(4), rs.getLong(5))));
    }

    private Map<String, Long> prices(String sql) {
        Map<String, Long> prices = new HashMap<>();
        query(() -> {
            jdbc.query(sql, rs -> {
                prices.put(rs.getString(1), rs.getLong(2));
            });
            return List.of();
        });
        return prices;
    }

    private <T> List<T> query(java.util.function.Supplier<List<T>> call) {
        if (!location.exists()) {
            return List.of();
        }
        try {
            List<T> rows = call.get();
            warned = false;
            return rows;
        } catch (DataAccessException e) {
            if (!warned) {
                warned = true;
                LOG.warn("Could not read {}: {}", location.path(), e.getMostSpecificCause().getMessage());
            }
            return List.of();
        }
    }
}
