package com.tradecore.server.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/** Share holdings, keyed by (trader, symbol). */
public final class HoldingDao extends JdbcDao<Holding, Holding.Key> {

    public HoldingDao() {
        super("holdings", "trader_id = ? AND symbol = ?");
    }

    @Override
    protected Holding mapRow(ResultSet row) throws SQLException {
        return new Holding(row.getString("trader_id"), row.getString("symbol"), row.getLong("quantity"));
    }

    @Override
    protected void bindKey(PreparedStatement statement, Holding.Key key) throws SQLException {
        statement.setString(1, key.traderId());
        statement.setString(2, key.symbol());
    }

    @Override
    public void insert(Connection connection, Holding h) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO holdings (trader_id, symbol, quantity) VALUES (?, ?, ?)")) {
            statement.setString(1, h.traderId());
            statement.setString(2, h.symbol());
            statement.setLong(3, h.quantity());
            statement.executeUpdate();
        }
    }

    @Override
    public boolean update(Connection connection, Holding h) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE holdings SET quantity = ? WHERE trader_id = ? AND symbol = ?")) {
            statement.setLong(1, h.quantity());
            statement.setString(2, h.traderId());
            statement.setString(3, h.symbol());
            return statement.executeUpdate() == 1;
        }
    }

    public List<Holding> findByTrader(Connection connection, String traderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT * FROM holdings WHERE trader_id = ? ORDER BY symbol")) {
            statement.setString(1, traderId);
            return query(statement, this::mapRow);
        }
    }

    /**
     * Adds {@code delta} shares (negative to remove). Adding creates the row if
     * needed; removing throws if the trader has no row or too few shares.
     */
    public void addShares(Connection connection, String traderId, String symbol, long delta) throws SQLException {
        if (delta < 0) {
            // Not an upsert: SQLite checks quantity >= 0 on the would-be inserted row before resolving the conflict.
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE holdings SET quantity = quantity + ? WHERE trader_id = ? AND symbol = ?")) {
                statement.setLong(1, delta);
                statement.setString(2, traderId);
                statement.setString(3, symbol);
                if (statement.executeUpdate() != 1) {
                    throw new SQLException(traderId + " holds no " + symbol);
                }
            }
            return;
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO holdings (trader_id, symbol, quantity) VALUES (?, ?, ?)"
                        + " ON CONFLICT (trader_id, symbol) DO UPDATE SET quantity = quantity + excluded.quantity")) {
            statement.setString(1, traderId);
            statement.setString(2, symbol);
            statement.setLong(3, delta);
            statement.executeUpdate();
        }
    }
}
