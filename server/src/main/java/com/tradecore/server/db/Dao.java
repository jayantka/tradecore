package com.tradecore.server.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/**
 * Generic data access object for one table. Every method takes the
 * {@link Connection} to use, so several DAO calls can share one transaction
 * (see {@link Database#inTransaction}).
 *
 * @param <T>  the entity type stored in the table
 * @param <ID> the type of the entity's primary key
 */
public interface Dao<T, ID> {

    Optional<T> findById(Connection connection, ID id) throws SQLException;

    List<T> findAll(Connection connection) throws SQLException;

    void insert(Connection connection, T entity) throws SQLException;

    /** Returns true if a row was updated. */
    boolean update(Connection connection, T entity) throws SQLException;

    /** Returns true if a row was deleted. */
    boolean delete(Connection connection, ID id) throws SQLException;
}
