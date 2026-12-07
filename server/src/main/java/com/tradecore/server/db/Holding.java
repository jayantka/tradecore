package com.tradecore.server.db;

/** One row of {@code holdings}: how many shares of a symbol a trader owns. */
public record Holding(String traderId, String symbol, long quantity) {

    /** Primary key of {@code holdings}. */
    public record Key(String traderId, String symbol) {
    }

    public Key key() {
        return new Key(traderId, symbol);
    }
}
