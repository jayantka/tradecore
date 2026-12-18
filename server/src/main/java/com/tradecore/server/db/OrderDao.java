package com.tradecore.server.db;

import com.tradecore.common.model.Side;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/** Accepted orders and their status. */
public final class OrderDao extends JdbcDao<OrderRecord, Long> {

    public OrderDao() {
        super("orders", "order_id = ?");
    }

    @Override
    protected OrderRecord mapRow(ResultSet row) throws SQLException {
        return new OrderRecord(
                row.getLong("order_id"),
                row.getString("trader_id"),
                row.getString("symbol"),
                Side.valueOf(row.getString("side")),
                OrderRecord.Type.valueOf(row.getString("order_type")),
                row.getLong("quantity"),
                row.getLong("limit_price_cents"),
                row.getLong("timestamp_millis"),
                row.getBytes("signature"),
                OrderRecord.Status.valueOf(row.getString("status")),
                row.getLong("filled_quantity"));
    }

    @Override
    protected void bindKey(PreparedStatement statement, Long orderId) throws SQLException {
        statement.setLong(1, orderId);
    }

    @Override
    public void insert(Connection connection, OrderRecord o) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO orders (order_id, trader_id, symbol, side, order_type, quantity, limit_price_cents,"
                        + " timestamp_millis, signature, status, filled_quantity, accepted_seq)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,"
                        // One writer thread, so this is a gap-free, durable arrival order.
                        + " (SELECT COALESCE(MAX(accepted_seq), 0) + 1 FROM orders))")) {
            statement.setLong(1, o.orderId());
            statement.setString(2, o.traderId());
            statement.setString(3, o.symbol());
            statement.setString(4, o.side().name());
            statement.setString(5, o.type().name());
            statement.setLong(6, o.quantity());
            statement.setLong(7, o.limitPriceCents());
            statement.setLong(8, o.timestampMillis());
            statement.setBytes(9, o.signature());
            statement.setString(10, o.status().name());
            statement.setLong(11, o.filledQuantity());
            statement.executeUpdate();
        }
    }

    /** Updates only the mutable part of an order: status and filled quantity. */
    @Override
    public boolean update(Connection connection, OrderRecord o) throws SQLException {
        return setStatus(connection, o.orderId(), o.status(), o.filledQuantity());
    }

    public boolean setStatus(Connection connection, long orderId, OrderRecord.Status status, long filledQuantity)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE orders SET status = ?, filled_quantity = ? WHERE order_id = ?")) {
            statement.setString(1, status.name());
            statement.setLong(2, filledQuantity);
            statement.setLong(3, orderId);
            return statement.executeUpdate() == 1;
        }
    }

    /** Moves a still-open order to a final status, keeping its filled quantity. */
    public boolean close(Connection connection, long orderId, OrderRecord.Status status) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE orders SET status = ? WHERE order_id = ? AND status = 'OPEN'")) {
            statement.setString(1, status.name());
            statement.setLong(2, orderId);
            return statement.executeUpdate() == 1;
        }
    }

    /**
     * Marks every still-open order EXPIRED. The server now restores open limit
     * orders at start-up instead (see {@code OrderRecovery}); this stays for
     * tools and tests that want a clean book.
     */
    public int expireAllOpen(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE orders SET status = 'EXPIRED' WHERE status = 'OPEN'")) {
            return statement.executeUpdate();
        }
    }

    /** Adds a fill to an order, marking it FILLED once nothing is left. */
    public void addFill(Connection connection, long orderId, long quantity) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE orders SET filled_quantity = filled_quantity + ?,"
                        + " status = CASE WHEN filled_quantity + ? >= quantity THEN 'FILLED' ELSE status END"
                        + " WHERE order_id = ?")) {
            statement.setLong(1, quantity);
            statement.setLong(2, quantity);
            statement.setLong(3, orderId);
            statement.executeUpdate();
        }
    }

    /**
     * Orders still open, in the order the exchange accepted them. Client
     * timestamps can tie or be wrong, so arrival sequence decides; rows from
     * before the sequence existed come first, by timestamp then id.
     */
    public List<OrderRecord> findOpen(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT * FROM orders WHERE status = 'OPEN'"
                        + " ORDER BY COALESCE(accepted_seq, 0), timestamp_millis, order_id")) {
            return query(statement, this::mapRow);
        }
    }

    /** All order ids ever accepted, so a reused id (a replay) can be refused after a restart. */
    public List<Long> findAllIds(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT order_id FROM orders")) {
            return query(statement, row -> row.getLong(1));
        }
    }
}
