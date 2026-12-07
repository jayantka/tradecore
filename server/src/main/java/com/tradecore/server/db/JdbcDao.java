package com.tradecore.server.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Shared JDBC plumbing for the DAOs: subclasses say how to map a row and how
 * to bind their key; finding, listing and deleting work the same for every table.
 */
abstract class JdbcDao<T, ID> implements Dao<T, ID> {

    /** Reads one entity from the current row. */
    @FunctionalInterface
    interface RowMapper<R> {
        R map(ResultSet row) throws SQLException;
    }

    private final String table;
    private final String keyWhere;

    /**
     * @param table    table name
     * @param keyWhere WHERE clause selecting one row by key, e.g. {@code "trade_id = ?"}
     */
    protected JdbcDao(String table, String keyWhere) {
        this.table = table;
        this.keyWhere = keyWhere;
    }

    protected abstract T mapRow(ResultSet row) throws SQLException;

    /** Binds the key to the placeholders of {@code keyWhere}, starting at index 1. */
    protected abstract void bindKey(PreparedStatement statement, ID id) throws SQLException;

    @Override
    public Optional<T> findById(Connection connection, ID id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT * FROM " + table + " WHERE " + keyWhere)) {
            bindKey(statement, id);
            List<T> rows = query(statement, this::mapRow);
            return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
        }
    }

    @Override
    public List<T> findAll(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM " + table)) {
            return query(statement, this::mapRow);
        }
    }

    @Override
    public boolean delete(Connection connection, ID id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM " + table + " WHERE " + keyWhere)) {
            bindKey(statement, id);
            return statement.executeUpdate() == 1;
        }
    }

    protected static <R> List<R> query(PreparedStatement statement, RowMapper<R> mapper) throws SQLException {
        List<R> rows = new ArrayList<>();
        try (ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                rows.add(mapper.map(resultSet));
            }
        }
        return rows;
    }
}
