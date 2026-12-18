# TradeCore design notes

A short guide to why TradeCore is built the way it is: where each Java concept shows up, and how we answer the
questions we expect at the final presentation.

## How TradeCore uses each lecture

Everything in TradeCore is built from the course material. The final project asks for at least three advanced
topics; TradeCore uses all six (GUIs, databases, multithreading, networks, servlets, Spring) and the other
lectures too.

| Lecture | Where TradeCore uses it |
|---|---|
| Weeks 1 to 2: Java basics, strings, methods, control flow | Everywhere; `switch` expressions such as `AccountRules.meets` and `OpenOrdersPanel.cell` |
| Week 3: Inheritance, overloading | `Order` → `LimitOrder`, `MarketOrder`; `MainFrame extends JFrame`; overloaded `connect(...)` in `SocketExchangeGateway` |
| Week 4: Abstract classes, interfaces, generics, sealed classes | Abstract `Order`; interfaces `TradingStrategy`, `ExchangeGateway`, `RequestHandler`; generic `OrderBook<T extends Order>`, `Dao<T, ID>`; sealed `SymbolMatcher.Command` |
| Week 5: Events, lambdas, collections | Every Swing listener (`ActionListener`, `DocumentListener` for the live password checklist, `ListSelectionListener` in the guide); lambdas for callbacks; `TreeMap`, `ArrayDeque`, `HashMap`, `EnumMap`, synchronized and concurrent collections |
| Week 6: Exceptions and I/O | Checked `TradeCoreException` family; CSV price history (`CsvBars`); `Properties` files for remembered settings (`ClientSettings`, `KnownServers`); key files (`ServerIdentity`) |
| Lecture 7: Swing GUIs | `TradingDesk` with `GridBagLayout` and `BorderLayout`; `JTable`, `JList`, `JComboBox`, radio-style toggle buttons, `JCheckBox`, menus, text areas, borders, tooltips; `GuideDialog`, `LoginDialog` |
| Lecture 8: Threads, synchronization, deadlock | One matching thread per symbol; `ExecutorService` writers; `AccountBook` locks two accounts in a fixed order (the lecture's resource-ordering fix for the dining philosophers); `SwingWorker` signs in off the event thread |
| Lecture 9: Networking | `ServerSocket` server with one reader and one writer thread per client (`SocketListener`, `ClientConnection`); objects over `ObjectInputStream` / `ObjectOutputStream`; client's address logged with `getRemoteSocketAddress` |
| Lecture 11: JDBC | SQLite through JDBC: `PreparedStatement` everywhere, transactions for settlement, primary and foreign keys and `CHECK` constraints in `schema.sql`, schema migration via `PRAGMA table_info` |
| Lecture 12: Servlets | `DashboardServlet` renders the dashboard page from an HTML template |
| Lecture 12: Spring | The web module: the data source, `TradeStore`, `MarketFeed` and services are beans wired by dependency injection and configured from `application.properties` |
| Lecture 13: Security | Message digests (SHA-256) for passwords, with salt from `SecureRandom` and repeated hashing; RSA signatures on every order; the sign-in uses the lecture's HTTPS-style hybrid scheme: a fresh AES key from `KeyGenerator` encrypts the password with `Cipher`, and RSA encrypts the AES key; server key fingerprints (digests) remembered by the client |
| Logging | SLF4J with Log4j 2 (`log4j2.xml` pattern layouts, console and file appenders); a separate audit log of every order decision |
| JUnit | 191 JUnit tests, one test class per class under test (`OrderBookTest`, `PasswordHasherTest`, ...) |
| Maven | Multi-module build (`common`, `engine`, `server`, `client`, `bots`, `web`), dependencies from Maven Central |
| Machine learning in Java | The ML bot: Weka linear regression on recent returns, momentum and volatility, evaluated out of sample against baselines |

## Java concepts and where they live

| Concept | Where | Why it is there |
|---|---|---|
| Encapsulation | `Order`, `Account`, `OrderBook` | `Order`'s fields are private and final except `filledQuantity`, which only `fill()` changes, and `fill()` rejects overfills. `Account` balances change only through `AccountBook`, under the account's lock. |
| Inheritance | `Order` → `LimitOrder`, `MarketOrder` | Shared identity and fill tracking live in the abstract base. Each subclass decides only whether it may trade at a price (`canTradeAt`). |
| Polymorphism | `canTradeAt`, `TradingStrategy` | The book's matching loop never checks the order type: it asks `incoming.canTradeAt(price)`. Every bot (MA crossover, market maker, noise trader, ML bot, buy and hold) implements `TradingStrategy`, so the same `LiveBot` and `Backtester` run any of them. |
| Interfaces | `ExchangeGateway`, `OrderSink`, `MatchingEngine` (server), `Dao<T, ID>` | The Swing client talks to `ExchangeGateway`, so it runs against the real exchange or the built-in `SimulatedMarket` unchanged. Server tests plug a `FakeEngine` into the `MatchingEngine` interface. |
| Generics | `OrderBook<T extends Order>`, `Dao<T, ID>`, `JdbcDao` | One book and one data-access base serve every order type and table with compile-time type checks. |
| Collections | `TreeMap`, `ArrayDeque`, `HashMap`, `ConcurrentHashMap`, `BlockingQueue` | `TreeMap` keeps price levels sorted, `ArrayDeque` keeps time order within a price, `HashMap` finds an order by id for cancels, and `BlockingQueue` hands orders to the matching thread. |
| Records, sealed types, switch patterns | `Trade`, `Quote`, `MatchResult`, `SymbolMatcher.Command` | Immutable values are safe to pass between threads. The sealed `Command` (`Submit`, `Cancel`, `Stop`) makes the matching thread's `switch` exhaustive. |
| Exceptions | `TradeCoreException` → `InvalidOrderException`, `InsufficientFundsException`, `MarketClosedException` | Checked exceptions make every rejection explicit. The message is exactly what the trader sees in the rejection. |
| Multithreading | `SymbolMatcher`, `AccountBook`, `SettlementService`, `ClientConnection` | One matching thread per symbol, account locks always taken in trader-id order (no deadlocks), one database writer thread, and a reader and writer thread per client. |
| I/O and JDBC | `Database`, DAOs, `CsvBars` | SQLite through JDBC with one transaction per trade. Historical prices come from CSV. |
| Networking | `SocketListener`, `ClientConnection`, `SocketExchangeGateway` | TCP with Java object streams, locked down by a deserialization allow-list (`ProtocolFilter`). |
| Security APIs | `OrderSignatures`, `PasswordHasher`, `CredentialCipher` | `java.security` RSA signatures on every order; salted, stretched SHA-256 digests for passwords; `javax.crypto` RSA + AES to encrypt the password on its way to the server. |
| Swing and the event thread | `TradingDesk`, `Edt` | Network callbacks hop to the Event Dispatch Thread through `Edt.onEdt` before touching components. |
| Design patterns | Observer (engine listeners), Strategy (`TradingStrategy`), Factory (`MatchingEngine.Factory`), Producer-consumer (`SymbolMatcher`), DAO | Each solves a specific problem here, not decoration. |

## Key decisions

**One thread per symbol owns its order book.** Only that thread touches the book, so the book needs no locks and
two orders on one symbol can never match at the same time. Symbols run in parallel, and a
quiet symbol's thread just sleeps on its queue.

**Funds are held at acceptance, not checked at settlement.** When an order is accepted, `AccountBook` holds its
cash (buy) or shares (sell). The engine can therefore never make a trade that the account cannot pay for. A market
buy holds cash at the top of the price band, and the engine is told never to fill it above that price.

**Durable before acknowledged.** An order is written to SQLite before the client hears "accepted". On start-up the
server rebuilds the books from the open orders, in their original arrival sequence, with only the unfilled
quantity, and holds their funds again.

**Money is integer cents.** No floating point ever touches a balance.

**The ML bot is judged after costs, out of sample, against baselines.** See "Evaluating the bots" below.

## Evaluating the bots

```bash
./mvnw -pl bots exec:java -Dexec.args="--evaluate"                    # sample data
./mvnw -pl bots exec:java -Dexec.args="--evaluate --csv path/to/AAPL.csv"
```

- The data is split **in time order**: 60% training, 20% validation, 20% test. It is never shuffled.
- Every strategy runs once over the whole history, so it only ever sees the past. It is then scored separately on
  the validation and test windows.
- Every fill pays costs: by default 5 basis points a side plus $1 a fill (`--cost-bps`, `--commission`).
- The ML bot is compared with an MA crossover, a random (noise) trader, buy and hold of the same quantity, and
  staying in cash.
- Metrics: return, annualized Sharpe ratio, max drawdown, number of fills, profit factor and total costs. Single
  backtests also report average closing P&L and the longest losing streak.
- `LookAheadCheck` proves no strategy peeks at the future. It rewrites every price after day k, and the strategy's
  trades up to day k must not change. It runs for every rule-based strategy and for the ML bot.

Treat the **test** rows as the honest result. Choose settings with the validation rows only, then look at test
once. If the ML bot cannot beat "never trade" on the test rows after costs, say so: that is a valid finding.

## Presentation questions

**1. Why a `TreeMap` instead of a `PriorityQueue`?**
A `PriorityQueue` of orders gives the best order, but cancelling one is O(n) and it cannot be walked in price order.
Depth snapshots ("10 best levels with total size") need that walk. The `TreeMap` keys are price levels, sorted best
first by its comparator. `firstEntry()` is the best price in O(log P), and each level's `ArrayDeque` keeps time
priority in O(1). An id index finds a cancelled order at once, then its level in O(log P).

**2. How do two symbols' threads avoid overspending one account?**
They never decide whether an account can pay. That is decided earlier, when the order is accepted: `AccountBook.reserve` holds the money under
the account's lock, so two concurrent orders cannot both claim the same cash (see
`AccountBookTest.concurrentOrdersOnDifferentSymbolsNeverHoldMoreCashThanTheAccountHas`). A fill only spends money
that its own order already holds. Settlement locks both accounts in trader-id order, so it cannot deadlock.

**3. What if a cancel arrives at the same time as a match?**
Both are commands on the same symbol's queue, and the one matching thread runs them in arrival order. If the order
filled first, the cancel finds nothing resting and the trader gets "order is not open". If the cancel came first,
the order leaves the book and later orders cannot hit it. If it partly filled first, only the rest is cancelled and
only the rest of its hold is released.

**4. What happens to open orders when the server crashes?**
They come back. Each order is in SQLite before it is acknowledged, and fills update it in the same transaction as
the trade. On start-up, `OrderRecovery` puts every open limit order back on the book for its unfilled quantity, in
arrival sequence (not timestamp), and holds its funds again. Open market orders are expired. See
`EngineIntegrationTest.restingOrdersSurviveARestartWithTheirRemainingQuantityAndTimePriority`.

**5. How are cash, holdings and the trade record updated atomically?**
`SettlementService.settle` runs in one JDBC transaction: the trade row, both cash balances, both holdings and both
orders' fill counts. Any failure, including a `CHECK (cash_cents >= 0)` constraint, rolls back all of it
(`SettlementServiceTest.failedSettlementRollsBackEverything`).

**6. Why is a single salted SHA-256 not enough for passwords?**
SHA-256 is built to be fast, so an attacker who steals the database can "iterate through plaintext passwords,
hash them, and match with the hash" (the Security lecture's own warning) billions of times a second. So we
**stretch** it: each password gets 16 random salt bytes from `SecureRandom`, then the digest is repeated 200,000
times. One honest login still takes a few hundredths of a second, but every guess costs an attacker 200,000
hashes. The number of rounds is stored with the hash, so it can be raised later; older hashes are upgraded at the
next login. (Purpose-built algorithms such as PBKDF2, bcrypt or Argon2 do the same job; we kept to the lecture's
`MessageDigest`.)

**6b. Is the password safe on the network?**
Yes. The server's first message is its RSA public key and a random nonce for that connection. The client makes a
fresh AES key with `KeyGenerator`, encrypts the password with it (`Cipher`, AES-GCM), and encrypts the AES key with
the server's RSA key: the hybrid scheme the Security lecture uses to explain HTTPS. The nonce is mixed into the
encryption, so a recorded login cannot be replayed on another connection
(`SecurityTest.thePasswordIsEncryptedAndCannotBeReplayedOnAnotherConnection`). The client remembers the server
key's fingerprint and warns if it ever changes, which is how it notices a machine pretending to be the exchange
(the lecture's "how did you REALLY know it was me?" problem, solved the way SSH does). Order traffic itself is
not encrypted; it is signed, so it cannot be forged or changed.

**7. What if a client disconnects halfway through sending an order?**
Java object streams deliver whole objects or nothing. A half-sent order makes `readObject` fail, the connection
closes, and nothing reaches the exchange. If the order had fully arrived, it is recorded and works normally. Resting
orders stay on the book after a disconnect, as on a real exchange.

**8. How does an order not execute twice after a reconnect or restart?**
Every order id ever accepted is remembered, and the set is reloaded from the database on start-up. A resent order
with a used id is refused (`ExchangeServerTest.usedOrderIdsSurviveARestart`). Ids are part of the signed payload, so
a replayed signed order is refused too.

**9. How do you know the ML bot has no look-ahead bias?**
By construction and by test. Its features at time t use only prices up to t, and it trains only on pairs whose
outcome is already known. Backtest orders fill on the next bar, never on the close the signal saw.
`LookAheadCheck` then changes every price after day k and checks the bot's trades up to day k are identical
(`RegressionBotTest.regressionBotDoesNotLookAhead`).

**10. How do you prove FIFO ordering under concurrency?**
Concurrency ends at the symbol's queue: the queue fixes arrival order, and one thread consumes it. Inside the book,
`OrderBookInvariantChecker` checks after every operation of 40,000 randomized ones that orders at each price are in
arrival order. It also checks that nothing is crossed, overfilled or lost.
`MatchingEngineTest.staysConsistentUnderConcurrentLoad` covers many threads submitting at once.

**11. Why does the web dashboard read SQLite directly?**
It reads only history (trades, candles, leaderboard), which is what the database is for. SQLite's WAL mode lets
readers run alongside the single writer without blocking it. Live data (quotes and order books) comes from the
exchange itself: the dashboard logs in as a read-only trader. The dashboard never writes, so the exchange stays the
only source of truth. The trade-off: the dashboard must run on the same machine as the database file.

**12. Where does polymorphism give a practical benefit?**
`Order.canTradeAt` lets one matching loop handle limit and market orders, including protected market orders,
without type checks. `TradingStrategy` lets the same five strategies run live against the exchange, in the
backtester and in the evaluation table without any changes. `ExchangeGateway` lets the client run against the real
server or an in-process simulation.
