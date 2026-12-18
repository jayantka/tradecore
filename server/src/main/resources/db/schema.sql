-- TradeCore exchange database (SQLite). All money is INTEGER cents.
-- CHECK constraints are the last line of defence: a settlement that would
-- push cash or shares below zero fails and its whole transaction rolls back.

CREATE TABLE IF NOT EXISTS traders (
    trader_id      TEXT    PRIMARY KEY,
    password_salt  BLOB,
    password_hash  BLOB,
    public_key     BLOB,
    cash_cents     INTEGER NOT NULL CHECK (cash_cents >= 0),
    created_millis INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS holdings (
    trader_id TEXT    NOT NULL REFERENCES traders (trader_id),
    symbol    TEXT    NOT NULL,
    quantity  INTEGER NOT NULL CHECK (quantity >= 0),
    PRIMARY KEY (trader_id, symbol)
);

CREATE TABLE IF NOT EXISTS orders (
    order_id          INTEGER PRIMARY KEY,
    trader_id         TEXT    NOT NULL REFERENCES traders (trader_id),
    symbol            TEXT    NOT NULL,
    side              TEXT    NOT NULL CHECK (side IN ('BUY', 'SELL')),
    order_type        TEXT    NOT NULL CHECK (order_type IN ('LIMIT', 'MARKET')),
    quantity          INTEGER NOT NULL CHECK (quantity > 0),
    limit_price_cents INTEGER NOT NULL,
    timestamp_millis  INTEGER NOT NULL,
    signature         BLOB,
    status            TEXT    NOT NULL,
    filled_quantity   INTEGER NOT NULL DEFAULT 0,
    -- Exchange-assigned arrival sequence: rebuilds time priority after a restart.
    -- Older databases get this column from Database.migrate().
    accepted_seq      INTEGER
);

CREATE TABLE IF NOT EXISTS trades (
    trade_id         INTEGER PRIMARY KEY,
    symbol           TEXT    NOT NULL,
    buy_order_id     INTEGER NOT NULL,
    sell_order_id    INTEGER NOT NULL,
    buyer_id         TEXT    NOT NULL REFERENCES traders (trader_id),
    seller_id        TEXT    NOT NULL REFERENCES traders (trader_id),
    price_cents      INTEGER NOT NULL CHECK (price_cents > 0),
    quantity         INTEGER NOT NULL CHECK (quantity > 0),
    timestamp_millis INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS trades_by_symbol ON trades (symbol, timestamp_millis);
CREATE INDEX IF NOT EXISTS orders_by_trader ON orders (trader_id);
