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
| Lecture 8: Threads, synchronization, deadlock | A fixed pool of matching threads serving one mailbox per symbol (`AtomicBoolean` compare-and-set keeps one thread per book); `ExecutorService` writers; `AccountBook` locks two accounts in a fixed order (the lecture's resource-ordering fix for the dining philosophers); `SwingWorker` signs in off the event thread |
| Lecture 9: Networking | `ServerSocket` server with one reader and one writer thread per client, as Java 21 virtual threads (`SocketListener`, `ClientConnection`); objects over `ObjectInputStream` / `ObjectOutputStream`; client's address logged with `getRemoteSocketAddress` |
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
| Collections | `TreeMap`, `ArrayDeque`, `HashMap`, `ConcurrentHashMap`, `BlockingQueue` | `TreeMap` keeps price levels sorted, `ArrayDeque` keeps time order within a price, `HashMap` finds an order by id for cancels, and a `ConcurrentLinkedQueue` is each symbol's mailbox. |
| Records, sealed types, switch patterns | `Trade`, `Quote`, `MatchResult`, `SymbolMatcher.Command` | Immutable values are safe to pass between threads. The sealed `Command` (`Submit`, `Cancel`, `Stop`) makes the matcher's `switch` exhaustive. |
| Exceptions | `TradeCoreException` → `InvalidOrderException`, `InsufficientFundsException`, `MarketClosedException` | Checked exceptions make every rejection explicit. The message is exactly what the trader sees in the rejection. |
| Multithreading | `SymbolMatcher`, `AccountBook`, `SettlementService`, `ClientConnection` | A fixed matching pool where each symbol is drained by one thread at a time, account locks always taken in trader-id order (no deadlocks), one database writer thread, and a virtual reader and writer thread per client. |
| I/O and JDBC | `Database`, DAOs, `CsvBars` | SQLite through JDBC with one transaction per trade. Historical prices come from CSV. |
| Networking | `SocketListener`, `ClientConnection`, `SocketExchangeGateway` | TCP with Java object streams, locked down by a deserialization allow-list (`ProtocolFilter`). |
| Security APIs | `OrderSignatures`, `PasswordHasher`, `CredentialCipher` | `java.security` RSA signatures on every order; salted, stretched SHA-256 digests for passwords; `javax.crypto` RSA + AES to encrypt the password on its way to the server. |
| Swing and the event thread | `TradingDesk`, `Edt` | Network callbacks hop to the Event Dispatch Thread through `Edt.onEdt` before touching components. |
| Design patterns | Observer (engine listeners), Strategy (`TradingStrategy`), Factory (`MatchingEngine.Factory`), Producer-consumer and actor mailboxes (`SymbolMatcher`), DAO | Each solves a specific problem here, not decoration. |

## Key decisions

**A shared pool of matching threads, one thread per book at a time.** The first version gave every symbol its own
thread. That was simple, but the thread count grew with the listing (1,000 symbols meant 1,000 threads, mostly
idle), and it could not be tuned. Now each symbol is an actor: a mailbox of commands plus its book. A fixed pool,
one thread per CPU core by default (`--matcher-threads N` to change it), serves whichever symbols have work. An
`AtomicBoolean` lets only one thread drain a symbol at a time, so the book still needs no locks, two orders on one
symbol still never match at the same time, and they still run in arrival order. A drain handles at most 64
commands and then requeues the symbol, so a flooded symbol cannot starve the others. An idle symbol costs a queue,
not a thread. Measured on a 15-core Mac with the same order flow: at 1,000 symbols the old design ran 1,005
engine threads at 67,000 orders/s; the pool runs 16 threads at 1.7 million orders/s (see
[SCALABILITY.md](SCALABILITY.md)).

**Virtual threads for client connections.** Each client keeps its own reader and writer, the lecture's
thread-per-connection model, but on Java 21 virtual threads. A blocked read or queue wait parks the virtual thread
and frees its carrier, so 43 connected bots run on the same 15 carrier threads that 1 client would. Code on those
threads uses `ReentrantLock` rather than `synchronized` for anything held across I/O, because in Java 21 blocking
inside `synchronized` pins the carrier.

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
