package com.tradecore.web.market;

import com.tradecore.web.TradeCoreProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

/** The exchange's SQLite database, read with JDBC. The web app only ever runs SELECTs on it. */
@Configuration
public class DatabaseConfig {

    /** Where the database file is; see {@link #resolve}. */
    @Bean
    public DatabaseLocation databaseLocation(TradeCoreProperties properties) {
        return new DatabaseLocation(resolve(Path.of(properties.db())));
    }

    @Bean
    public DataSource dataSource(DatabaseLocation location) {
        SQLiteConfig config = new SQLiteConfig();
        config.setBusyTimeout(2_000); // the server writes in WAL mode, so reads rarely wait
        SQLiteDataSource dataSource = new SQLiteDataSource(config);
        dataSource.setUrl("jdbc:sqlite:" + location.path());
        return dataSource;
    }

    /**
     * A relative path that does not exist in the working directory is tried in
     * the parent too: {@code spring-boot:run} starts in {@code web/}, while the
     * server writes {@code tradecore.db} in the repo root.
     */
    static Path resolve(Path configured) {
        if (configured.isAbsolute() || Files.exists(configured)) {
            return configured.toAbsolutePath().normalize();
        }
        Path parent = Path.of("..").resolve(configured);
        return (Files.exists(parent) ? parent : configured).toAbsolutePath().normalize();
    }

    /** The database file; {@link #exists()} is checked before each query so a missing file is never created. */
    public record DatabaseLocation(Path path) {

        public boolean exists() {
            return Files.isRegularFile(path);
        }
    }
}
