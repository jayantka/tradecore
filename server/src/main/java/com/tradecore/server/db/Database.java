package com.tradecore.server.db;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The exchange's SQLite database. Each unit of work gets its own connection,
 * so any thread may read; writes go through {@link SettlementService}, which
 * runs on one thread because SQLite allows a single writer at a time.
 */
public final class Database {

    private static final Logger LOG = LoggerFactory.getLogger(Database.class);
    private static final String SCHEMA_RESOURCE = "/db/schema.sql";

    /** A piece of JDBC work that may throw {@link SQLException}. */
    @FunctionalInterface
    public interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private final String url;
    private final Properties properties = new Properties();

    private Database(String url) {
        this.url = url;
        properties.setProperty("foreign_keys", "true");
        // WAL lets readers (logins, the web layer) run while settlement writes.
        properties.setProperty("journal_mode", "WAL");
        properties.setProperty("busy_timeout", "5000");
    }

    /** Opens (creating if needed) the database file and applies the schema. */
    public static Database open(Path file) throws SQLException {
        Database database = new Database("jdbc:sqlite:" + file.toAbsolutePath());
        database.createSchema();
        LOG.info("Database ready at {}", file.toAbsolutePath());
        return database;
    }

    /** Runs read work on a fresh connection, outside any transaction. */
    public <T> T read(SqlWork<T> work) throws SQLException {
        try (Connection connection = connect()) {
            return work.run(connection);
        }
    }

    /**
     * Runs work in one transaction: it commits if the work returns normally and
     * rolls back completely if it throws, so either every change lands or none does.
     */
    public <T> T inTransaction(SqlWork<T> work) throws SQLException {
        try (Connection connection = connect()) {
            connection.setAutoCommit(false);
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            }
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, properties);
    }

    private void createSchema() throws SQLException {
        String schema = loadSchema();
        inTransaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                for (String sql : schema.split(";")) {
                    if (!sql.isBlank()) {
                        statement.execute(sql);
                    }
                }
            }
            return null;
        });
    }

    private static String loadSchema() {
        try (InputStream in = Database.class.getResourceAsStream(SCHEMA_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing " + SCHEMA_RESOURCE + " on the classpath");
            }
            StringBuilder sql = new StringBuilder();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                if (!line.strip().startsWith("--")) {
                    sql.append(line).append('\n');
                }
            }
            return sql.toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
