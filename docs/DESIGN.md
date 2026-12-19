# TradeCore design notes

These notes explain how we built TradeCore and why. The first part goes through the lectures and where each one
shows up in our code. After that we describe the main design decisions we made and how we tested the trading bots.

## How TradeCore uses each lecture

The final project asked for at least three of the advanced topics. We used all six (GUIs, databases,
multithreading, networking, servlets and Spring), and the earlier lectures show up all over the code as well.

| Lecture | Where we use it |
|---|---|
| Weeks 1 to 2: Java basics, strings, methods, control flow | Everywhere, for example the `switch` expressions in `AccountRules.meets` and `OpenOrdersPanel.cell` |
| Week 3: Inheritance, overloading | `Order` is the parent of `LimitOrder` and `MarketOrder`; `MainFrame extends JFrame`; `SocketExchangeGateway` has overloaded `connect(...)` methods |
| Week 4: Abstract classes, interfaces, generics | `Order` is abstract; `TradingStrategy`, `ExchangeGateway` and `RequestHandler` are interfaces; `OrderBook<T extends Order>` and `Dao<T, ID>` are generic |
| Week 5: Events, lambdas, collections | All the Swing listeners (`ActionListener`, a `DocumentListener` for the password checklist, a `ListSelectionListener` in the guide), lambdas for callbacks, and `TreeMap`, `ArrayDeque`, `HashMap`, `EnumMap` and concurrent collections |
| Week 6: Exceptions and I/O | Our own checked `TradeCoreException` classes, reading price history from CSV (`CsvBars`), `Properties` files for saved settings (`ClientSettings`, `KnownServers`), and the server's key files (`ServerIdentity`) |
| Lecture 7: Swing GUIs | `TradingDesk` uses `GridBagLayout` and `BorderLayout`, with `JTable`, `JList`, `JComboBox`, toggle buttons, `JCheckBox`, menus, text areas, borders and tooltips. `GuideDialog` and `LoginDialog` are dialogs |
| Lecture 8: Threads, synchronization, deadlock | A fixed pool of matching threads (an `AtomicBoolean` makes sure only one thread works on a book at a time), `ExecutorService` writer threads, and `AccountBook`, which always locks two accounts in the same order. That is the resource-ordering fix from the dining philosophers example. `SwingWorker` does the sign-in away from the event thread |
| Lecture 9: Networking | A `ServerSocket` server with a reader and a writer thread for each client (`SocketListener`, `ClientConnection`), objects sent with `ObjectInputStream` and `ObjectOutputStream`, and each client's address logged with `getRemoteSocketAddress` |
| Lecture 11: JDBC | SQLite through JDBC, with `PreparedStatement` for every query, a transaction for every trade, primary keys, foreign keys and `CHECK` constraints in `schema.sql`, and a schema upgrade that uses `PRAGMA table_info` |
| Lecture 12: Servlets | `DashboardServlet` builds the dashboard page from an HTML template |
| Lecture 12: Spring | The web module. The data source, `TradeStore`, `MarketFeed` and the services are beans connected by dependency injection and configured in `application.properties` |
| Lecture 13: Security | SHA-256 message digests for passwords, with a salt from `SecureRandom` and many rounds of hashing; RSA signatures on every order; the sign-in uses the HTTPS-style scheme from the lecture, where a new AES key from `KeyGenerator` encrypts the password and RSA encrypts the AES key; and the client remembers a digest (fingerprint) of each server's key |
| Logging | SLF4J with Log4j 2 (pattern layouts and console and file appenders in `log4j2.xml`), plus a separate audit log of every order decision |
| JUnit | About 200 tests, with one test class for each class we test (`OrderBookTest`, `PasswordHasherTest` and so on) |
| Maven | A multi-module build (`common`, `engine`, `server`, `client`, `bots`, `web`) with dependencies from Maven Central |
| Machine learning in Java | The ML bot, which uses Weka linear regression on recent returns, momentum and volatility |

### Things we used that go beyond the lectures

A few parts of the project use Java features or libraries that weren't covered in class. We wanted to be clear
about which ones:

- **Java 21 virtual threads** for client connections (explained below), and `CompletableFuture` so the server
  can wait for an order to be saved before it replies.
- **Records, sealed interfaces and pattern matching in `switch`** for small immutable values like `Trade` and
  `Quote` and for the commands sent to a symbol's mailbox.
- **AES-GCM and RSA-OAEP.** The lecture showed the idea of encrypting a message with AES and the AES key with RSA.
  We used these two specific modes because they also detect if the encrypted data was changed.
- **FlatLaf** to make Swing look more modern and **JFreeChart** for the candlestick chart.
- **JUnit 5** instead of JUnit 4. The ideas are the same, but the annotations are a little different.

## Java concepts and where they are

| Concept | Where | Why we used it |
|---|---|---|
| Encapsulation | `Order`, `Account`, `OrderBook` | The fields of `Order` are private and final except `filledQuantity`, which only `fill()` changes, and `fill()` refuses to overfill. An `Account`'s balances only change through `AccountBook`, while it holds that account's lock. |
| Inheritance | `Order`, `LimitOrder`, `MarketOrder` | The parent class keeps everything the order types share, like the id and how much has filled. Each subclass only decides whether it can trade at a given price (`canTradeAt`). |
| Polymorphism | `canTradeAt`, `TradingStrategy` | The matching loop never checks what type of order it has. It just calls `incoming.canTradeAt(price)`. All the bots implement `TradingStrategy`, so `LiveBot` and `Backtester` can run any of them. |
| Interfaces | `ExchangeGateway`, `OrderSink`, `MatchingEngine` (server side), `Dao<T, ID>` | The Swing client only talks to `ExchangeGateway`, so it runs the same way against the real exchange or the built-in `SimulatedMarket`. In the server tests we plug a `FakeEngine` into the `MatchingEngine` interface. |
| Generics | `OrderBook<T extends Order>`, `Dao<T, ID>`, `JdbcDao` | One order book class and one data access class work for every order type and every table, and the compiler checks the types. |
| Collections | `TreeMap`, `ArrayDeque`, `HashMap`, `ConcurrentHashMap`, `ConcurrentLinkedQueue` | `TreeMap` keeps the prices sorted, `ArrayDeque` keeps the orders at one price in time order, `HashMap` finds an order by id when it is cancelled, and each symbol's mailbox is a `ConcurrentLinkedQueue`. |
| Records and sealed types | `Trade`, `Quote`, `MatchResult`, `SymbolMatcher.Command` | Values that can't change are safe to pass between threads. Because `Command` is sealed (`Submit`, `Cancel`, `Stop`), the compiler checks that the matcher's `switch` handles every case. |
| Exceptions | `TradeCoreException`, with `InvalidOrderException`, `InsufficientFundsException` and `MarketClosedException` under it | Checked exceptions force us to handle every way an order can be rejected, and the exception message is what the trader sees. |
| Multithreading | `SymbolMatcher`, `AccountBook`, `SettlementService`, `ClientConnection` | The matching thread pool, account locks taken in trader id order, one database writer thread, and a reader and writer thread per client. |
| I/O and JDBC | `Database`, the DAO classes, `CsvBars` | SQLite through JDBC with one transaction per trade, and historical prices read from CSV files. |
| Networking | `SocketListener`, `ClientConnection`, `SocketExchangeGateway` | TCP with Java object streams. `ProtocolFilter` only allows our own message classes to be deserialized, so a client can't send the server arbitrary objects. |
| Security | `OrderSignatures`, `PasswordHasher`, `CredentialCipher` | RSA signatures from `java.security` on every order, salted and stretched SHA-256 for passwords, and RSA and AES from `javax.crypto` to encrypt the password on the way to the server. |
| Swing and the event thread | `TradingDesk`, `Edt` | Callbacks from the network thread go through `Edt.onEdt` so they only change components on the Event Dispatch Thread. |
| Design patterns | Observer (engine listeners), Strategy (`TradingStrategy`), Factory (`MatchingEngine.Factory`), producer and consumer (the symbol mailboxes and the settlement queue), DAO | |

## Main design decisions

**A shared pool of matching threads.** In our first version every symbol had its own matching thread. That was
easy to get right, but the number of threads grew with the number of symbols (1,000 symbols meant 1,000 threads,
most of them doing nothing), and there was no way to tune it. Rohith changed this so each symbol has a mailbox of
commands and its own order book, and a fixed pool of threads (one per CPU core by default, or
`--matcher-threads N`) works on whichever symbols have something waiting. An `AtomicBoolean` lets only one thread
work on a symbol at a time, so the book still needs no locks, two orders on the same symbol are never matched at
the same time, and they are still handled in the order they arrived. A thread handles at most 64 commands for one
symbol before putting it back in line, so a very busy symbol can't hold up the rest. A symbol with no orders just
costs an empty queue. On a 15-core Mac with 1,000 symbols, the old version used 1,005 threads and handled about
67,000 orders per second, and the pool uses 16 threads and handles about 1.7 million (see
[SCALABILITY.md](SCALABILITY.md)).

**Virtual threads for client connections.** Every client still gets its own reader and writer thread, like the
thread-per-connection server from the networking lecture, but they are Java 21 virtual threads. When a virtual
thread is waiting to read, it doesn't hold an operating system thread, so the 43 bot connections in our demo run
on the same 15 underlying threads that one client would. For anything that is locked while doing I/O we used
`ReentrantLock` instead of `synchronized`, because in Java 21 blocking inside `synchronized` ties up the
underlying thread.

**Holding funds when an order is accepted.** When an order is accepted, `AccountBook` sets aside the cash (for a
buy) or shares (for a sell). That way the engine can never make a trade the account can't pay for. A market buy
holds enough cash for the top of the allowed price range, and the engine won't fill it above that price.

**Saving an order before replying.** An order is written to SQLite before the client is told it was accepted.
When the server starts, it rebuilds the order books from the open orders in their original order, with only the
part that hasn't filled, and holds their funds again.

**Money as whole cents.** All prices and balances are `long` cents, so we never have floating point rounding in
an account.

## Testing the trading bots

```bash
./mvnw -pl bots exec:java -Dexec.args="--evaluate"                    # sample data
./mvnw -pl bots exec:java -Dexec.args="--evaluate --csv path/to/AAPL.csv"
```

A backtest can easily make a bot look better than it is, so we set up the evaluation like this:

- The data is split **in time order** into 60% training, 20% validation and 20% test, and never shuffled.
- Each strategy runs once over the whole history, so at any point it has only seen the past. We then score it
  separately on the validation and the test period.
- Every fill pays trading costs, by default 5 basis points per side plus $1 per fill (`--cost-bps`,
  `--commission`).
- We compare the ML bot with a moving-average crossover, a random (noise) trader, buying and holding the same
  number of shares, and never trading.
- We report return, annualized Sharpe ratio, maximum drawdown, number of fills, profit factor and total costs.
- `LookAheadCheck` tests that no strategy uses future prices. It changes every price after day k and checks that
  the strategy's trades up to day k stay the same. We run it on every rule-based strategy and on the ML bot.

These are our results on the sample data (`data/sample/DEMO-daily.csv`):

| Period | Strategy | Return | Sharpe | Max drawdown | Fills |
|---|---|---|---|---|---|
| Validation | ML regression | +3.99% | 2.68 | 1.02% | 19 |
| Validation | MA crossover 20/50 | +3.58% | 1.92 | 2.01% | 3 |
| Validation | Random | −15.07% | −2.29 | 17.27% | 30 |
| Validation | Buy and hold | +5.28% | 2.51 | 2.00% | 0 |
| Validation | Never trade | 0.00% | 0.00 | 0.00% | 0 |
| Test | ML regression | −4.15% | −2.08 | 4.81% | 6 |
| Test | MA crossover 20/50 | −0.45% | −0.51 | 1.28% | 1 |
| Test | Random | −15.43% | −2.25 | 16.95% | 25 |
| Test | Buy and hold | −4.98% | −2.28 | 5.53% | 0 |
| Test | Never trade | 0.00% | 0.00 | 0.00% | 0 |

The ML bot looked good on the validation period, but on the test period, which it had never been tuned on, it
lost money and did worse than never trading. It did lose a little less than buy and hold in a falling market,
and it beat the random trader by a wide margin. We think the main reason is that the sample data is a random
walk, so there is no real pattern for the model to learn, and the good validation result was mostly luck. This
is why we treat the test rows as our real result. Ideas for improving the bot are in the README under
"Limitations and future work".
