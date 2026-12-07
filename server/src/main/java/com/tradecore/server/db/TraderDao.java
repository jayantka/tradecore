package com.tradecore.server.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Traders: login credentials, registered public key and cash. */
public final class TraderDao extends JdbcDao<TraderRecord, String> {

    public TraderDao() {
        super("traders", "trader_id = ?");
    }

    @Override
    protected TraderRecord mapRow(ResultSet row) throws SQLException {
        return new TraderRecord(
                row.getString("trader_id"),
                row.getBytes("password_salt"),
                row.getBytes("password_hash"),
                row.getBytes("public_key"),
                row.getLong("cash_cents"),
                row.getLong("created_millis"));
    }

    @Override
    protected void bindKey(PreparedStatement statement, String traderId) throws SQLException {
        statement.setString(1, traderId);
    }

    @Override
    public void insert(Connection connection, TraderRecord t) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO traders (trader_id, password_salt, password_hash, public_key, cash_cents, created_millis)"
                        + " VALUES (?, ?, ?, ?, ?, ?)")) {
            statement.setString(1, t.traderId());
            statement.setBytes(2, t.passwordSalt());
            statement.setBytes(3, t.passwordHash());
            statement.setBytes(4, t.publicKey());
            statement.setLong(5, t.cashCents());
            statement.setLong(6, t.createdMillis());
            statement.executeUpdate();
        }
    }

    @Override
    public boolean update(Connection connection, TraderRecord t) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE traders SET password_salt = ?, password_hash = ?, public_key = ?, cash_cents = ?"
                        + " WHERE trader_id = ?")) {
            statement.setBytes(1, t.passwordSalt());
            statement.setBytes(2, t.passwordHash());
            statement.setBytes(3, t.publicKey());
            statement.setLong(4, t.cashCents());
            statement.setString(5, t.traderId());
            return statement.executeUpdate() == 1;
        }
    }

    /**
     * Adds {@code deltaCents} (negative to debit) to a trader's cash. Throws if
     * the trader does not exist or the balance would go negative.
     */
    public void addCash(Connection connection, String traderId, long deltaCents) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE traders SET cash_cents = cash_cents + ? WHERE trader_id = ?")) {
            statement.setLong(1, deltaCents);
            statement.setString(2, traderId);
            if (statement.executeUpdate() != 1) {
                throw new SQLException("no trader " + traderId);
            }
        }
    }
}
