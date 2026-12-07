package com.tradecore.web;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code tradecore.*} in application.properties; any of them can
 * be overridden on the command line, e.g. {@code --tradecore.exchange.port=9191}.
 *
 * @param exchange the exchange server to watch
 * @param db       the exchange's SQLite database file
 */
@ConfigurationProperties("tradecore")
public record TradeCoreProperties(Exchange exchange, String db) {

    public record Exchange(boolean enabled, String host, int port, String user, String password) {
    }
}
