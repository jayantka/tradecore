# TradeCore

A real-time stock exchange and algorithmic trading platform in Java (CS6103 Section I final project).
Human traders (Swing client) and bots send signed orders to a central exchange server. A price-time
priority matching engine fills them, each trade settles atomically in SQLite, and every client sees it live.

**Demo: Dec 10 · Feature freeze: Dec 8**

## Requirements

- JDK 21 or newer (the build targets Java 21)
- Nothing else: `./mvnw` downloads Maven the first time

## Build and run

```bash
./mvnw verify                        # compile and run all tests
./mvnw install -DskipTests           # once, and after changing common/engine
./mvnw -pl server exec:java          # exchange server
./mvnw -pl client exec:java          # Swing client
./mvnw -pl web spring-boot:run       # web layer: http://localhost:8080/api/health
```

On Windows use `mvnw.cmd` instead of `./mvnw`.

## Modules and owners

| Module | What it holds | Owner |
|---|---|---|
| `common` | Shared model (`Order`, `LimitOrder`, `MarketOrder`, `Trade`, `Quote`), socket protocol messages, checked exceptions, listener interfaces | Everyone; changes need team agreement |
| `engine` | Order books, price-time matching, per-symbol matching threads | Pranav |
| `server` | TCP server and protocol handling, JDBC settlement, RSA signatures, password hashing, risk checks | Rohith |
| `client` | Swing GUI: order book, candlestick charts, portfolio, P&L | Jayant |
| `bots` | `TradingStrategy` bots, backtesting (ML bot: Pranav) | Jayant |
| `web` | Spring Boot REST endpoints and servlet dashboard | Jayant |

## Conventions

- **Prices are `long` cents** everywhere (`Prices.parse("101.25") == 10125`). Convert only for display, CSV and JSON.
- **Hold funds when an order is accepted**, not only at settlement, so a resting order can never push a balance negative.
- **Settlement runs on one thread.** SQLite allows one writer at a time, so matching threads hand trades to a single settlement queue.
- **Call `ObjectOutputStream.reset()` after every message write**, otherwise a re-sent object arrives in its old state.
- **Swing updates go through `SwingUtilities.invokeLater`.** Never touch components from a socket or timer thread.
- Work on a branch (`feat/<name>` or `fix/<name>`), open a PR to `main`, and keep CI green.

## Open decisions (week 1)

- [ ] Review and freeze the `common` model and protocol messages
- [ ] Which bytes an order signature covers, and how clients register their public keys
- [ ] Database schema: traders, holdings, orders, trades
- [ ] Listed symbols and starting cash and shares for the demo
