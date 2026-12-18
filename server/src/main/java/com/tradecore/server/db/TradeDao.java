package com.tradecore.server.db;

import com.tradecore.common.model.Trade;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Executed trades. Trades are facts: they are inserted, never changed. */
public final class TradeDao extends JdbcDao<Trade, Long> {

    public TradeDao() {
        super("trades", "trade_id = ?");
    }

    @Override
    protected Trade mapRow(ResultSet row) throws SQLException {
        return new Trade(
                row.getLong("trade_id"),
                row.getString("symbol"),
                row.getLong("buy_order_id"),
                row.getLong("sell_order_id"),
                row.getString("buyer_id"),
                row.getString("seller_id"),
                row.getLong("price_cents"),
                row.getLong("quantity"),
                row.getLong("timestamp_millis"));
    }

    @Override
    protected void bindKey(PreparedStatement statement, Long tradeId) throws SQLException {
        statement.setLong(1, tradeId);
    }

    @Override
    public void insert(Connection connection, Trade t) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO trades (trade_id, symbol, buy_order_id, sell_order_id, buyer_id, seller_id, price_cents,"
                        + " quantity, timestamp_millis) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            statement.setLong(1, t.tradeId());
            statement.setString(2, t.symbol());
            statement.setLong(3, t.buyOrderId());
            statement.setLong(4, t.sellOrderId());
            statement.setString(5, t.buyerId());
            statement.setString(6, t.sellerId());
            statement.setLong(7, t.priceCents());
            statement.setLong(8, t.quantity());
            statement.setLong(9, t.timestampMillis());
            statement.executeUpdate();
        }
    }

    /** Trades cannot be edited. */
    @Override
    public boolean update(Connection connection, Trade t) {
        throw new UnsupportedOperationException("trades are immutable");
    }

    /** Most recent trades for a symbol, newest first. */
    public List<Trade> findRecent(Connection connection, String symbol, int limit) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT * FROM trades WHERE symbol = ? ORDER BY timestamp_millis DESC, trade_id DESC LIMIT ?")) {
            statement.setString(1, symbol);
            statement.setInt(2, limit);
            return query(statement, this::mapRow);
        }
    }

    /** The price of each symbol's most recent trade, so a restart keeps the price band where trading left it. */
    public Map<String, Long> lastPrices(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                // SQLite returns the other columns from the row holding MAX(trade_id).
                "SELECT symbol, price_cents, MAX(trade_id) FROM trades GROUP BY symbol")) {
            Map<String, Long> prices = new HashMap<>();
            for (Map.Entry<String, Long> row : query(statement, r -> Map.entry(r.getString(1), r.getLong(2)))) {
                prices.put(row.getKey(), row.getValue());
            }
            return prices;
        }
    }

    public long maxTradeId(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT COALESCE(MAX(trade_id), 0) FROM trades")) {
            return query(statement, row -> row.getLong(1)).get(0);
        }
    }
}
