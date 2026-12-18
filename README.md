# TradeCore

[![CI](https://github.com/jayantka/tradecore/actions/workflows/ci.yml/badge.svg)](https://github.com/jayantka/tradecore/actions/workflows/ci.yml)

A real-time stock exchange and algorithmic trading platform in Java, built as the final project for
CS6103 by Jayant Katiyar, Pranav Ramkumar and Rohith Anbu.

Human traders (Swing desktop client) and trading bots send signed orders to a central exchange server. A
price-time priority matching engine fills them, each trade settles atomically in SQLite, and every client sees
it live. A web dashboard shows the same market in a browser.

## Features

- **Exchange server** over TCP with its own protocol, sign-in and registration, RSA-signed orders and risk checks
- **Matching engine** with price-time priority, limit and market orders, partial fills and cancels, on a small
  shared pool of matching threads whose size does not grow with the number of symbols
- **Atomic settlement** in SQLite: cash and shares move in one transaction, and every decision goes to an audit log
- **Swing client** with an order book, candlestick charts, portfolio, open orders and live P&L
- **Trading bots** on one `TradingStrategy` interface: moving-average crossover, market maker, noise trader and a
  Weka machine-learning bot, all runnable live or in a backtest
- **Web dashboard** (Spring Boot REST API and a servlet page) with tickers, candles, order book, time and sales and
  a P&L leaderboard

## Architecture

```mermaid
flowchart LR
    subgraph clients[Clients]
        C[Swing client<br/>TradeCoreClient, TradingDesk]
        B[Bots<br/>LiveBot, TradingStrategy]
    end
    G[common<br/>SocketExchangeGateway,<br/>Message protocol, Order model]
    subgraph server[Exchange server]
        S[ExchangeService<br/>login, signatures, dispatch]
        R[RiskChecker<br/>limits and holds]
        ST[SettlementService]
        EA[EngineAdapter]
    end
    subgraph engine[Matching engine]
        M[MatchingEngine] --> SM[SymbolMatcher<br/>mailbox per symbol, shared thread pool] --> OB[OrderBook<br/>price-time priority]
    end
    DB[(SQLite<br/>tradecore.db)]
    W[Web dashboard<br/>Spring Boot REST, servlet]

    C -- signed orders --> G
    B -- signed orders --> G
    G -- TCP :9090 --> S
    S --> R
    S --> EA --> M
    M -- trades --> S
    S --> ST -- one transaction per trade --> DB
    S -. trades, quotes, books .-> G
    W -. reads trades .-> DB
    W -. live feed .-> S
```

One order's path: the client or bot signs it, the server verifies the signature, runs the risk checks and holds
the cash or shares, the engine matches it in that symbol's turn on the matching pool, and the trade comes back to the server,
which settles it in SQLite and broadcasts it to every client.

## Technologies

| Area | Technology |
|---|---|
| Language and build | Java 21, Maven (six modules, Maven Wrapper included) |
| Desktop client | Swing, FlatLaf, JFreeChart |
| Networking | TCP sockets, Java object streams |
| Concurrency | Actor-style mailboxes on a fixed thread pool, Java 21 virtual threads, `ReentrantLock`, executors |
| Storage | SQLite through JDBC, with a generic `Dao<T, ID>` |
| Security | RSA order signatures, salted and stretched SHA-256 password digests, RSA + AES encrypted sign-in (`java.security`, `javax.crypto`) |
| Web | Spring Boot REST, servlets |
| Machine learning | Weka linear regression |
| Quality | JUnit 5, Log4j 2 through SLF4J, GitHub Actions on every pull request |

## Requirements

- JDK 21 or newer
- Nothing else: `./mvnw` downloads Maven the first time (on Windows, use `mvnw.cmd`)

## Quick start: the full demo

```bash
./mvnw install -DskipTests                                   # once: build every module
./mvnw -pl server exec:java                                  # terminal 1: exchange on port 9090
./mvnw -pl client exec:java -Dexec.args="--server localhost" # terminal 2: client and demo bots
./mvnw -pl web spring-boot:run                               # terminal 3: dashboard at http://localhost:8080/dashboard
```

The client opens a sign-in window. The first time, choose **Create account**: new traders start with $100,000
and 1,000 shares of each listed stock. A getting-started guide opens after your first sign-in (and any time with
**F1**). The demo bots start trading straight away, so the book and charts move as soon as you sign in.

To run the tests: `./mvnw verify`.

## Running each part

### Exchange server

```bash
./mvnw -pl server exec:java -Dexec.args="--port 9090 --db tradecore.db"
```

To list more symbols, pass a CSV file of `SYMBOL,PRICE` lines (the price is only where trading starts):
`-Dexec.args="--symbols data/symbols.csv"` lists 20. The client, bots and dashboard take the list from the server,
and the demo bots put a market maker and a noise trader on every symbol.

Type `close`, `open` or `status` in its terminal to stop or resume taking orders; `status` also shows the
matching threads, queued and handled orders, the busiest symbols and how many clients are signed in. The engine
uses one matching thread per CPU core; `--matcher-threads N` sets the number. Delete `tradecore.db` (or pass
a new `--db` file) to start from fresh accounts.

On first start the server also creates its RSA key pair, `tradecore-server.key` and `tradecore-server.key.pub`,
next to the database (both are git-ignored). Keep them: clients remember the key's fingerprint, and deleting the
files makes every client warn that the server's identity changed.

### Client

| Command | What it does |
|---|---|
| `./mvnw -pl client exec:java` | Client and demo bots on a built-in simulated market, no server needed |
| `... -Dexec.args="--server HOST[:PORT]"` | Sign-in window, then client and demo bots on the real exchange |
| `... -Dexec.args="--server localhost --no-bots"` | The same, without the demo bots |
| `... -Dexec.args="--server localhost --user NAME --password PW"` | Signs in without the window |

- **Sign in** and **Create account** are separate modes. A new username is 3 to 20 characters and starts with a
  letter. A new password needs at least 8 characters, a letter, and a number or symbol, and must not contain the
  username; the window ticks these off as you type. Five wrong passwords lock an account for a minute, and the
  message says how many tries are left.
- **Remember me** fills in the server and username next time (stored in `~/.tradecore/client.properties`; the
  password is never stored).
- The password is encrypted before it is sent: RSA + AES, as in the Java Security lecture. The first sign-in to a
  server remembers its key fingerprint (`~/.tradecore/known-servers.properties`); if the key ever changes, the
  client warns you before sending your password.
- **Help** has the getting-started guide (F1), a glossary and the keyboard shortcuts. Every part of the screen has
  a tooltip, and the order ticket explains each order in plain words and asks you to confirm it (you can turn
  that off). Stocks are listed with their company names, the **My trades** tab lists every fill since you
  signed in, and the Positions tab shows your account value next to what it was worth at sign-in.
- **File → Sign Out / Switch User…** (Shift+Ctrl+L, or ⇧⌘L on a Mac) returns to the sign-in window. Open orders
  stay on the exchange and the demo bots keep trading.
- The demo bots sign in under their own names with `--bot-password` (default `tradecore-bots`).

### Bots and backtesting

```bash
./mvnw -pl bots exec:java                                    # MA crossover on data/sample/DEMO-daily.csv
./mvnw -pl bots exec:java -Dexec.args="--strategy ml"        # the ML bot
./mvnw -pl bots exec:java -Dexec.args="--csv path/to/AAPL.csv --fast 10 --slow 40 --qty 50"
```

Options: `--strategy ma|noise|ml` (default `ma`), `--csv`, `--symbol`, `--qty`, `--cash` (dollars),
`--fast` and `--slow` (MA windows), `--out` (report folder, default `target/backtest`), and trading costs
`--cost-bps` (basis points per side) and `--commission` (dollars per fill).

`--evaluate` scores the ML bot against an MA crossover, a random trader, buy and hold and staying in cash, on a
chronological 60/20/20 train, validation and test split, after costs, with Sharpe ratio, drawdown and profit
factor. See [docs/DESIGN.md](docs/DESIGN.md) for how to read it, plus the design notes and presentation Q&A.

- Strategies implement `TradingStrategy` (`onTick`, `onFill`) and trade through `OrderSink`, so the same code
  runs live (`LiveBot`, one exchange connection and thread per bot) and in the `Backtester`.
- Included: `MovingAverageCrossover`, `MarketMaker`, `NoiseTrader` and `RegressionBot`. The client's demo fleet
  runs market makers on all four stocks, trend and noise traders, and the ML bot on AAPL.
- **ML bot (`RegressionBot`):** a Weka linear regression predicts the next price move from recent returns,
  momentum and volatility, retraining on a sliding window. It is long or flat only: it buys when the predicted
  move beats a fraction of recent volatility and sells back to flat when the prediction is that far negative.
- Backtests read daily CSVs with a `Date,Open,High,Low,Close[,Adj Close],Volume` header (Yahoo Finance exports
  work). Orders fill on the next bar, so a strategy never trades on a price it has not seen. Reports show total
  return against buy and hold, max drawdown and win rate; the equity curve and fills go to the report folder.
- `data/sample/DEMO-daily.csv` is synthetic (generated by `SampleData`), not real market data.

### Web dashboard

```bash
./mvnw -pl web spring-boot:run                     # or: java -jar web/target/web-0.1.0-SNAPSHOT.jar
```

It watches the exchange on `localhost:9090` for live quotes and order books and reads `tradecore.db` for trades,
candles and the leaderboard. It can start before or after the server and reconnects if the server restarts. To
point it elsewhere: `-Dspring-boot.run.arguments="--tradecore.exchange.port=9191 --tradecore.db=/path/to/tradecore.db"`.

- `/dashboard`: tickers, candles, order book, leaderboard, and time and sales, refreshed every second
- REST: `/api/quotes`, `/api/quotes/{symbol}`, `/api/book/{symbol}`, `/api/trades?symbol=&limit=`,
  `/api/candles/{symbol}?seconds=5&count=60`, `/api/leaderboard?limit=20`, `/api/symbols`, `/api/health`.
  Prices are in cents.
- The leaderboard ranks everyone who has traded by trading P&L: cash from sales minus cash paid, plus net
  shares bought valued at the last price.

## How it works

### Matching

Each side of a symbol's book is a `TreeMap` from price to a first-in, first-out queue of resting orders. Bids
sort highest first and asks lowest first, so the best price is always the first entry, and within a price the
oldest order trades first. An incoming order trades at the resting order's price. Whatever a limit order cannot
fill rests on the book; whatever a market order cannot fill is cancelled. Cancels find orders through an id map,
so they never scan the book.

### Order checks

In this order: well formed, the signed-in trader's own, signature verifies, market open, listed symbol, at most
100,000 shares, limit price within 20% of the last trade, value at most $10M, order id never used before. Then
the cash (for buys) or shares (for sells; no short selling) are held until the order fills or closes.

### Correctness under concurrency

- **One thread at a time per order book, without a thread per symbol.** Each symbol has a mailbox (a queue of
  orders and cancels). A fixed pool of matching threads, one per CPU core, serves whichever symbols have work: a
  flag lets only one thread drain a symbol at a time, in arrival order, so the book needs no locks. Idle symbols
  use no thread, and a busy one gives its thread back every 64 orders so it cannot starve the rest.
- **Client connections run on Java 21 virtual threads.** Each client still has its own reader and writer, but a
  virtual thread costs kilobytes, not a megabyte, so thousands of clients share a few operating system threads.
- **Funds are held when an order is accepted**, not only at settlement, so a resting order can never push a
  balance negative.
- **Settlement runs on one thread.** SQLite allows one writer, so matching threads hand trades to a single
  settlement queue, and each trade settles in one transaction.
- **Account pairs are locked in a fixed order** with `ReentrantLock`, so two trades cannot deadlock.
- A stress test in `MatchingEngineTest` sends 16,000 random orders from 8 threads and checks that no trade is
  reported twice, no order is overfilled and the book never ends up crossed. Other tests list 500 symbols on 4
  threads, check that no book is ever entered by two threads at once, and check that orders finish in arrival order.

### Storage and logs

SQLite tables: `traders` (salted, stretched SHA-256 password digest, public key, cash), `holdings`, `orders` (with signatures) and
`trades` (schema in `server/src/main/resources/db/schema.sql`). Every order decision and trade is also written to
`logs/trade-audit.log`. Trade ids continue from the highest one in the database, so a restart never reuses one. An order is written
to the database before the client is told it was accepted, and on start-up the server puts every open limit
order back on the book (remaining quantity, original time priority, funds held again), so a crash or restart
loses no resting orders. Open market orders are expired.

## Protocol (for writing your own client or bot)

Open a socket to the server and use object streams, calling `ObjectOutputStream.reset()` after every write.

1. Read the server's `ServerHello(serverPublicKey, nonce)`. Encrypt your password with
   `CredentialCipher.seal(password, serverKey, nonce)` and send `LoginRequest(username, sealedPassword, publicKey,
   mode)`, where `publicKey` is `PublicKey.getEncoded()` of an RSA key pair from `OrderSignatures.newKeyPair()`
   and `mode` is `SIGN_IN`, `CREATE_ACCOUNT` or `SIGN_IN_OR_CREATE`. `SocketExchangeGateway` does all of this for
   you. The `LoginResponse` carries the symbols and your balances.
2. Send each order as `PlaceOrderRequest(order, OrderSignatures.sign(order, privateKey))`. The client chooses the
   order id, and the server refuses any id it has seen before, even across restarts, so generate ids with a
   random high part.
3. Results come back as `OrderAck`s. Trades, quotes and books are broadcast as `TradeEvent`, `QuoteEvent` and
   `BookEvent`.

`SocketExchangeGateway` (in `common/gateway`) implements all of this behind the `ExchangeGateway` interface, and
the client and bots use it directly.

## Modules and owners

| Module | What it holds | Owner |
|---|---|---|
| `common` | Shared model (`Order`, `LimitOrder`, `MarketOrder`, `Trade`, `Quote`), protocol messages, checked exceptions, listener interfaces, socket gateway | Shared by the team |
| `engine` | Order books, price-time matching, shared matching thread pool | Pranav Ramkumar |
| `server` | TCP server and protocol, JDBC settlement, RSA signatures, password hashing, risk checks | Rohith Anbu |
| `client` | Swing GUI: sign-in, order book, candlestick charts, portfolio, P&L | Jayant Katiyar |
| `bots` | `TradingStrategy` bots and backtesting (ML bot: Pranav Ramkumar) | Jayant Katiyar |
| `web` | Spring Boot REST endpoints and servlet dashboard | Jayant Katiyar |

## Conventions

- **Prices are `long` cents** everywhere (`Prices.parse("101.25") == 10125`), converted only for display, CSV
  and JSON.
- **Swing updates go through `SwingUtilities.invokeLater`.** No socket or timer thread touches components.
- Engine listeners run on engine threads, so they stay quick and hand database or socket work to other threads.

See [docs/SCALABILITY.md](docs/SCALABILITY.md) for capacity numbers and a no-cost hosting plan.

## Known limitations and next steps

What TradeCore does not do yet, and what we would do next.

**Market data**
- Prices start from fixed reference values in `data/symbols.csv`, and after that move only through trading on
  TradeCore itself. Next: seed starting prices from a real market data feed, and add a market-maker bot that
  quotes around live real-world prices so the simulated market follows the real one. The exchange would still
  run without the feed if it is unavailable.
- The market is quiet for its first half minute while the bots start, and the bots are simple (market makers,
  random noise traders, two trend followers, one ML bot). Next: more varied strategies, so prices behave more
  like a real market.

**Machine learning**
- The ML bot (Weka linear regression on recent returns, momentum and volatility) does not beat doing nothing on
  data it has not seen. That is expected: the sample data is a random walk and the live market is mostly random.
  Next: a version that predicts up or down (Weka classification) and reports how often it is right, and an
  evaluation on a price series with a known pattern next to a random one, to show the model finds patterns when
  they exist.
- The bot is long-only, always trades a fixed size and uses market orders. Next: position sizing and limit
  orders.

**Trading features**
- A trader's own orders can trade with each other (no self-trade prevention), and there are no stop orders or
  order changes (cancel and place again instead).
- The My trades tab shows fills since you signed in; the server has no request for older trade history. Next: a
  history request backed by the `trades` table.
- New accounts get 1,000 shares of every listed stock, so with 20 stocks the account is worth millions. Next:
  make the starting holdings configurable per server.

**Security**
- The sign-in is encrypted (RSA + AES) and every order is signed, but order and market traffic after sign-in is
  not encrypted. Next: use the AES key from the sign-in to encrypt the whole session.
- Clients trust a server's key the first time they see it and warn if it changes (as SSH does); there is no
  certificate authority. Next: a server certificate signed by a key the clients already trust.
- Passwords are salted and stretched SHA-256 digests, as taught in the Security lecture. Purpose-built password
  hashes (PBKDF2, bcrypt, Argon2) would be stronger.

**Scale and operations**
- One server process with one SQLite writer. Next steps are listed in
  [docs/SCALABILITY.md](docs/SCALABILITY.md): batching database commits, pushing dashboard updates instead of
  polling every second, and splitting symbols across servers.
- Running the full demo takes three terminals and Maven. Next: a single launcher script or packaged jars.

**Usability**
- The getting-started guide describes the screen in words rather than pointing at it. Next: an interactive tour
  that highlights each panel in turn.
