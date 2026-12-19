# TradeCore

[![CI](https://github.com/jayantka/tradecore/actions/workflows/ci.yml/badge.svg)](https://github.com/jayantka/tradecore/actions/workflows/ci.yml)

TradeCore is a small stock exchange with an algorithmic trading platform on top, written in Java. We built it as
our final project for CS6103 (Jayant Katiyar, Pranav Ramkumar and Rohith Anbu).

People trade from a Swing desktop client and trading bots trade from their own programs. Both send signed orders
to a central exchange server, where a matching engine pairs buyers with sellers by price and then by time. Every
trade is settled in a SQLite database in one transaction and sent live to everyone who is connected. There is
also a web dashboard that shows the same market in a browser.

We wanted a project that would bring most of the course together in one working system: Swing, threads,
networking, JDBC, servlets and Spring, security, machine learning with Weka, logging, Maven and JUnit.
[docs/DESIGN.md](docs/DESIGN.md) goes through each lecture and the code that uses it.

## What it does

- **Exchange server.** Runs over TCP with our own message protocol. Traders sign in or create an account, every
  order is signed with RSA, and every order goes through risk checks before it reaches the engine.
- **Matching engine.** Price-time priority with limit and market orders, partial fills and cancels. A small,
  fixed pool of threads serves all the symbols.
- **Settlement.** Cash and shares move in a single database transaction per trade, and every order decision is
  written to an audit log.
- **Desktop client.** Order book, candlestick chart, order ticket, positions, open orders, a list of your own
  trades and live profit and loss. A getting-started guide and tooltips explain the screen to new users.
- **Trading bots.** All bots implement one `TradingStrategy` interface: a moving-average crossover, a market
  maker, a random "noise" trader and a machine-learning bot that uses Weka. The same bot code runs live against
  the exchange or in a backtest on historical prices.
- **Web dashboard.** Spring Boot REST endpoints plus a servlet page with tickers, candles, the order book, recent
  trades and a leaderboard.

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

This is what happens to one order. The client (or bot) signs it and sends it to the server. The server checks the
signature, runs the risk checks and puts a hold on the cash or shares the order needs. The engine then matches it
when that symbol's turn comes up on the thread pool. Any trade goes back to the server, which settles it in SQLite
and sends it to every client.

## Technologies

| Area | What we used |
|---|---|
| Language and build | Java 21, Maven with six modules (the Maven Wrapper is included) |
| Desktop client | Swing, with FlatLaf for the look and JFreeChart for the candlestick chart |
| Networking | TCP sockets and Java object streams |
| Concurrency | Executors, a fixed thread pool, `ReentrantLock`, concurrent collections, Java 21 virtual threads |
| Storage | SQLite through JDBC, with a generic `Dao<T, ID>` |
| Security | RSA signatures on orders, salted and stretched SHA-256 password hashes, RSA and AES to encrypt the sign-in |
| Web | Spring Boot REST and a servlet |
| Machine learning | Weka linear regression |
| Testing and logging | JUnit 5, Log4j 2 through SLF4J, GitHub Actions running the tests on every pull request |

## Running it

You need JDK 21 or newer. Nothing else has to be installed: `./mvnw` downloads Maven the first time it runs (on
Windows, use `mvnw.cmd`).

### The full demo

```bash
./mvnw install -DskipTests                                   # once, to build every module
./mvnw -pl server exec:java                                  # terminal 1: the exchange, on port 9090
./mvnw -pl client exec:java -Dexec.args="--server localhost" # terminal 2: the client and the demo bots
./mvnw -pl web spring-boot:run                               # terminal 3: dashboard at http://localhost:8080/dashboard
```

The client opens a sign-in window. The first time, choose **Create account**. New traders start with $100,000
and 1,000 shares of each listed stock. After your first sign-in a short getting-started guide opens (you can
reopen it any time with F1). The demo bots start trading right away, so the order book and chart start moving
soon after you sign in.

To run all the tests: `./mvnw verify`.

### Exchange server

```bash
./mvnw -pl server exec:java -Dexec.args="--port 9090 --db tradecore.db"
```

By default the exchange lists four stocks. To list more, pass a CSV file of `SYMBOL,PRICE` lines, where the price
is just where trading starts. `--symbols data/symbols.csv` lists 20 stocks. The client, the bots and the
dashboard all get the list from the server, so nothing else needs to change.

While the server is running you can type `close`, `open` or `status` in its terminal. `close` and `open` stop and
resume trading, and `status` shows the matching threads, how many orders are queued and handled, the busiest
symbols and how many clients are signed in. The engine uses one matching thread per CPU core, and
`--matcher-threads N` changes that. To start over with fresh accounts, delete `tradecore.db` or point `--db` at a
new file.

The first time it starts, the server also makes an RSA key pair, `tradecore-server.key` and
`tradecore-server.key.pub`, next to the database (git ignores both). Clients remember this key's fingerprint, so
if you delete the files, every client will warn that the server's identity has changed.

### Client

| Command | What it does |
|---|---|
| `./mvnw -pl client exec:java` | Client and demo bots on a built-in practice market, with no server needed |
| `... -Dexec.args="--server HOST[:PORT]"` | Sign-in window, then the client and demo bots on a real exchange |
| `... -Dexec.args="--server localhost --no-bots"` | The same, without the demo bots |
| `... -Dexec.args="--server localhost --user NAME --password PW"` | Signs in without showing the window |

Some details of the client:

- Signing in and creating an account are separate modes in the sign-in window. A new username has 3 to 20
  characters and starts with a letter. A new password needs at least 8 characters, a letter, and a number or a
  symbol, and it can't contain the username. The window ticks these rules off as you type. Five wrong passwords
  lock the account for a minute.
- "Remember me" saves the server and username (never the password) in `~/.tradecore/client.properties`.
- The password is encrypted before it is sent, using RSA and AES the way the Security lecture describes HTTPS.
  The client also remembers each server's key fingerprint in `~/.tradecore/known-servers.properties` and warns
  you before sending your password if the key ever changes.
- The Help menu has the getting-started guide, a glossary of trading terms and the keyboard shortcuts. Most of
  the screen has tooltips, and the order ticket describes each order in plain words and asks you to confirm it
  before sending (this can be turned off).
- Stocks are shown with their company names. The **My trades** tab lists everything you have traded since you
  signed in, and the Positions tab compares your account value now with its value when you signed in.
- **File → Sign Out / Switch User…** (Shift+Ctrl+L, or ⇧⌘L on a Mac) goes back to the sign-in window. Your open
  orders stay on the exchange and the bots keep trading.
- The demo bots sign in under their own names using `--bot-password` (default `tradecore-bots`).

### Bots and backtesting

```bash
./mvnw -pl bots exec:java                                    # MA crossover on data/sample/DEMO-daily.csv
./mvnw -pl bots exec:java -Dexec.args="--strategy ml"        # the ML bot
./mvnw -pl bots exec:java -Dexec.args="--csv path/to/AAPL.csv --fast 10 --slow 40 --qty 50"
./mvnw -pl bots exec:java -Dexec.args="--evaluate"           # compare the ML bot with simple baselines
```

Options: `--strategy ma|noise|ml` (default `ma`), `--csv`, `--symbol`, `--qty`, `--cash` (in dollars), `--fast`
and `--slow` (moving-average windows), `--out` (report folder, default `target/backtest`), and the trading costs
`--cost-bps` (basis points per side) and `--commission` (dollars per fill).

- Every strategy implements `TradingStrategy` (`onTick`, `onFill`) and places orders through `OrderSink`. That is
  what lets the same class run live (`LiveBot`, which gives each bot its own connection and thread) and in the
  `Backtester`.
- The strategies are `MovingAverageCrossover`, `MarketMaker`, `NoiseTrader` and `RegressionBot`, plus
  `BuyAndHold` and `NeverTrade`, which we use as baselines. When the client starts the demo bots, every listed
  stock gets a market maker and a noise trader, NVDA and TSLA get a trend follower each, and the ML bot trades AAPL.
- `RegressionBot` uses Weka linear regression to predict the next price move from the last few returns, momentum
  and volatility, and it retrains on a sliding window as new prices come in. It either holds shares or holds
  nothing: it buys when the predicted rise is large compared with recent volatility and sells when the predicted
  fall is.
- Backtests read daily price CSVs with a `Date,Open,High,Low,Close[,Adj Close],Volume` header, which is the
  format Yahoo Finance exports. Orders fill on the next day's prices, so a strategy can never trade on a price it
  hasn't seen yet. Reports show total return compared with buy and hold, maximum drawdown and win rate, and the
  equity curve and fills are saved to the report folder.
- `--evaluate` runs the ML bot and the baselines on a 60/20/20 split of the data in time order and reports
  return, Sharpe ratio, drawdown and profit factor after trading costs. Our results are in
  [docs/DESIGN.md](docs/DESIGN.md).
- `data/sample/DEMO-daily.csv` is made up (generated by `SampleData`). It is not real market data.

### Web dashboard

```bash
./mvnw -pl web spring-boot:run                     # or: java -jar web/target/web-0.1.0-SNAPSHOT.jar
```

The dashboard connects to the exchange on `localhost:9090` for live quotes and order books, and reads
`tradecore.db` for trades, candles and the leaderboard. It can start before or after the server and reconnects if
the server restarts. To point it somewhere else:
`-Dspring-boot.run.arguments="--tradecore.exchange.port=9191 --tradecore.db=/path/to/tradecore.db"`.

- `/dashboard` shows tickers, candles, the order book, the leaderboard and recent trades, refreshed every second.
- The REST endpoints are `/api/quotes`, `/api/quotes/{symbol}`, `/api/book/{symbol}`, `/api/trades?symbol=&limit=`,
  `/api/candles/{symbol}?seconds=5&count=60`, `/api/leaderboard?limit=20`, `/api/symbols` and `/api/health`.
  Prices are in cents.
- The leaderboard ranks everyone who has traded by their trading profit: money received from sales minus money
  paid for purchases, plus any shares they bought, valued at the last price.

## How it works

### Matching

Each side of a symbol's order book is a `TreeMap` from price to a first-in, first-out queue of orders. Bids are
sorted highest first and asks lowest first, so the best price is always the first entry, and at the same price
the oldest order trades first. A trade happens at the price of the order that was already waiting. If a limit
order can't be filled completely, the rest waits in the book. If a market order can't be filled, the rest is
cancelled. A map from order id to order lets us cancel without searching the whole book.

### Checks on every order

In this order: the order is well formed, belongs to the trader who is signed in, has a valid signature, the market
is open, the symbol is listed, the size is at most 100,000 shares, a limit price is within 20% of the last trade,
the total value is at most $10M, and the order id hasn't been used before. If all of that passes, the cash (for
a buy) or the shares (for a sell, since there is no short selling) are held until the order fills or is closed.

### Concurrency

- **One thread at a time per order book.** Each symbol has a mailbox, which is a queue of orders and cancels. A
  fixed pool of matching threads, one per CPU core, works on whichever symbols have something waiting. A flag
  makes sure only one thread works on a symbol at a time and that it handles the mailbox in arrival order, so the
  book itself needs no locks. A symbol with nothing to do doesn't use a thread, and a busy symbol hands its thread
  back after 64 orders so it can't hold up the others.
- **Client connections.** Each client has its own reader and writer thread. These are Java 21 virtual threads,
  which are much cheaper than normal threads, so many clients can be connected at once.
- **Holding funds when the order is accepted.** Because the money or shares are set aside before the order
  reaches the engine, a trade can never make a balance go negative.
- **One settlement thread.** SQLite only allows one writer at a time, so all trades go through a single
  settlement queue, and each trade is one transaction.
- **No deadlocks between accounts.** When a trade locks two accounts, it always locks them in the same order
  (by trader id), using `ReentrantLock`.
- **Stress tests.** `MatchingEngineTest` sends 16,000 random orders from 8 threads and checks that no trade is
  reported twice, no order is filled more than its size and the book never ends up crossed. Other tests run 500
  symbols on 4 threads and check that two threads never work on the same book and that orders finish in the
  order they arrived.

### Storage and logs

The SQLite tables are `traders` (password hash, public key and cash), `holdings`, `orders` (with their
signatures) and `trades`. The schema is in `server/src/main/resources/db/schema.sql`. Every order decision and
trade is also written to `logs/trade-audit.log`.

An order is saved to the database before the client is told it was accepted. When the server starts, it puts
every open limit order back in the book with its remaining quantity and its original place in the queue, and holds
its funds again, so a restart or crash doesn't lose any waiting orders. Market orders that were still open are
expired. Trade ids continue from the highest one in the database, so they are never reused.

## Protocol (for writing your own client or bot)

Open a socket to the server and use object streams, calling `ObjectOutputStream.reset()` after every write.

1. The server speaks first with a `ServerHello(serverPublicKey, nonce)`. Encrypt the password with
   `CredentialCipher.seal(password, serverKey, nonce)` and send `LoginRequest(username, sealedPassword, publicKey,
   mode)`. `publicKey` is `PublicKey.getEncoded()` of an RSA key pair made with `OrderSignatures.newKeyPair()`,
   and `mode` is `SIGN_IN`, `CREATE_ACCOUNT` or `SIGN_IN_OR_CREATE`. The `LoginResponse` contains the listed
   symbols and your balances.
2. Send each order as `PlaceOrderRequest(order, OrderSignatures.sign(order, privateKey))`. The client picks the
   order id, and the server refuses any id it has already seen, even after a restart, so ids should have a random
   high part.
3. Replies come back as `OrderAck`s. Trades, quotes and order books are broadcast as `TradeEvent`, `QuoteEvent`
   and `BookEvent`.

`SocketExchangeGateway` in `common/gateway` does all of this behind the `ExchangeGateway` interface. Our client
and bots use it, so a new bot doesn't need to deal with the protocol directly.

## Modules and who wrote them

| Module | What's in it | Main author |
|---|---|---|
| `common` | Shared model (`Order`, `LimitOrder`, `MarketOrder`, `Trade`, `Quote`), protocol messages, exceptions, listener interfaces, the socket gateway | All three of us |
| `engine` | Order books, price-time matching, the shared matching thread pool | Pranav Ramkumar |
| `server` | TCP server and protocol, JDBC settlement, signatures, password hashing, risk checks | Rohith Anbu |
| `client` | Swing GUI: sign-in, order book, candlestick chart, portfolio, profit and loss | Jayant Katiyar |
| `bots` | Trading strategies and backtesting (the ML bot is Pranav's) | Jayant Katiyar |
| `web` | Spring Boot REST endpoints and the servlet dashboard | Jayant Katiyar |

## Conventions we followed

- **Prices are stored as `long` cents** everywhere (`Prices.parse("101.25") == 10125`). We only convert to dollars
  for display, CSV and JSON, so no floating point ever touches a balance.
- **Swing components are only changed on the event dispatch thread**, through `SwingUtilities.invokeLater`.
- **Engine listeners run on engine threads**, so they have to be quick. Anything slow, like a database write or
  a socket send, is handed to another thread.

[docs/SCALABILITY.md](docs/SCALABILITY.md) has our performance measurements and notes on hosting.

## Limitations and future work

These are the things TradeCore doesn't do yet, and what we would do next.

**Market data**
- Prices start from fixed values in `data/symbols.csv` and after that only move through trading on TradeCore.
  A next step would be to take starting prices from a real market data feed and add a market-maker bot that
  quotes around the real prices, so our market follows the real one. The exchange should still work without the
  feed if it's down.
- The market is quiet for the first half minute while the bots start up, and the bots are fairly simple. More
  varied strategies would make prices behave more like a real market.

**Machine learning**
- On data it hasn't seen, the ML bot doesn't do better than not trading at all. We think this is expected: the
  sample data is a random walk and the live market is mostly random, so there isn't much to learn. Next we would
  try a version that only predicts up or down (Weka classification) and report how often it's right, and compare
  it on a price series that has a known pattern against a random one.
- The bot only buys or sells back to zero, always uses the same size and uses market orders. Position sizing and
  limit orders would be the next improvements.

**Trading features**
- A trader's own buy and sell orders can trade with each other, and there are no stop orders or order changes
  (you cancel and place a new order instead).
- The My trades tab only shows trades since you signed in, because the server has no way to ask for older
  history. A history request reading the `trades` table would fix that.
- New accounts get 1,000 shares of every listed stock, so with 20 stocks an account is worth millions. The
  starting holdings should be a server setting.

**Security**
- The sign-in is encrypted and every order is signed, but the rest of the traffic isn't encrypted. We could use
  the AES key from the sign-in to encrypt the whole session.
- Clients trust a server's key the first time they see it and warn if it changes (the way SSH does). There is no
  certificate authority behind it.
- Passwords are salted and stretched SHA-256 hashes, as covered in the Security lecture. Algorithms designed for
  passwords, such as PBKDF2, bcrypt or Argon2, would be stronger.

**Scale and running it**
- There is one server process with one SQLite writer. [docs/SCALABILITY.md](docs/SCALABILITY.md) lists what we
  would change to handle more load.
- The full demo needs three terminals and Maven. A launcher script or packaged jars would make it easier.

**Usability**
- The getting-started guide describes the screen in words. An interactive tour that highlights each panel would
  be easier for new users.
