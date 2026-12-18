package com.tradecore.client.prefs;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A small {@code key=value} text file in the user's TradeCore folder
 * ({@code ~/.tradecore}, or {@code -Dtradecore.home=DIR}), read and written
 * with {@link Properties}. Saving problems are logged, never shown: losing a
 * remembered username is not worth interrupting the trader for.
 */
class SettingsFile {

    private static final Logger LOG = LoggerFactory.getLogger(SettingsFile.class);

    private final Path file;
    private final String comment;
    private final Properties values = new Properties();

    SettingsFile(Path file, String comment) {
        this.file = file;
        this.comment = comment;
        if (Files.exists(file)) {
            try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                values.load(in);
            } catch (IOException | IllegalArgumentException e) {
                LOG.warn("Ignoring unreadable settings file {}: {}", file, e.getMessage());
            }
        }
    }

    /** {@code ~/.tradecore}, unless {@code -Dtradecore.home} says otherwise. */
    static Path home() {
        String override = System.getProperty("tradecore.home");
        return override != null ? Path.of(override) : Path.of(System.getProperty("user.home"), ".tradecore");
    }

    synchronized String get(String key) {
        return values.getProperty(key);
    }

    synchronized void put(String key, String value) {
        if (value == null) {
            values.remove(key);
        } else {
            values.setProperty(key, value);
        }
        save();
    }

    private void save() {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                values.store(out, comment);
            }
        } catch (IOException e) {
            LOG.warn("Could not save {}: {}", file, e.getMessage());
        }
    }
}
