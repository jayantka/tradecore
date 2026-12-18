# Scalability and low-cost hosting

## Where the limits are

Measured on a 2-core cloud VM (December 2026), Java 21:

| Component | Throughput | Notes |
|---|---|---|
| `OrderBook.match`, one thread | about 2.8 million orders/s | `TreeMap` levels plus `ArrayDeque` FIFO |
| `MatchingEngine`, 4 symbols | about 245,000 orders/s | Includes the hand-off to the symbol's mailbox on the matching pool |

The matching engine is not the bottleneck. Per order, the costs that matter are:

1. **The SQLite write.** Each accepted order is committed before the client is acknowledged (that is what makes
   crash recovery safe). SQLite runs in WAL mode with `synchronous=NORMAL`, so commits do not wait for a disk
   sync. A server crash loses nothing, and only an OS crash or power cut can drop the last few commits. This is
   still the slowest step, and it is fine for hundreds of orders per second.
2. **RSA signature checks.** One `SHA256withRSA` verify per order, a fraction of a millisecond.
3. **Broadcasts.** Every trade, quote and book update is serialized once per connected client.

For a class demo with a few people and the bot fleet, this has a lot of headroom.

## More symbols

Start the server with `--symbols FILE` (a CSV of `SYMBOL,PRICE` lines; `data/symbols.csv` lists 20). Nothing
else needs configuring: the client, bots and dashboard all take the symbol list from the server at login.

| Listed symbols | Engine throughput (2-core VM) |
|---|---|
| 4 | about 150,000 orders/s |
| 20 | about 190,000 orders/s |
| 100 | about 240,000 orders/s |

What makes this cheap:

- **Symbols share a fixed pool of matching threads** (one per CPU core; `--matcher-threads N` to change it).
  Each symbol is a mailbox that only one pool thread drains at a time, so books still need no locks and
  different symbols still match in parallel, but the thread count no longer grows with the listing.
- **Client connections use virtual threads**, so each client's reader and writer cost kilobytes rather than an
  operating system thread.
- **Quiet symbols are re-published once a second instead of every 250 ms.** Market data used to send every
  symbol's quote and book to every client 4 times a second whether or not anything changed. With 20 symbols and
  40 bot connections, that is most of the traffic. A changed book still goes out on the next 250 ms tick.
- **The dashboard's ticker row scrolls sideways**, so a long list does not push the chart off the screen.

The practical limit is the demo bots, not the exchange: two bot connections per symbol. For 100+ symbols, start
the client with `--no-bots` and run a few bots of your own.

## Threads: one per symbol versus a shared pool

The first engine gave every symbol its own matching thread. Feedback in review: that does not scale to many
symbols and cannot be tuned. The engine now uses a fixed pool. Same order flow (4 producers, 400,000 random limit
orders, 15-core Mac, Java 21):

| Listed symbols | Before: engine threads | Before: orders/s | After: engine threads | After: orders/s |
|---|---|---|---|---|
| 4 | 5 | 899,000 | 5 | 874,000 |
| 100 | 104 | 602,000 | 16 | 1,150,000 |
| 1,000 | 1,005 | 67,000 | 16 | 1,726,000 |

(Engine threads = matching threads plus the market data thread.) With hundreds of threads, the operating system
spends its time switching between them; the pool keeps one busy thread per core, and each drain handles a batch of
up to 64 orders before moving on.

Live, with `data/symbols.csv` (20 symbols) and the demo bot fleet (43 connections), the server has 15 `matcher`
threads, 15 virtual-thread carriers (`ForkJoinPool-1-worker`) and the JVM's own threads: none per client and none
per symbol. Type `status` in the server terminal to see it:

```
market is open
matching: 15 shared threads for 20 symbols; 0 orders queued, 393 handled
busiest: META 24, AMZN 22, INTC 22
clients: 43 signed in (on virtual threads); 45 platform threads in the JVM
```

## What was changed for scale

- **Slow clients cannot stall the exchange.** This was already in place: each client has a bounded outbound queue
  and is disconnected if it falls behind.
- **The dashboard only polls while its tab is visible**, so idle browser tabs put no load on the web server or
  the database.
- **Login hashing runs outside the registration lock**, so slow PBKDF2 logins do not queue behind each other.

## If you need more (not needed for the course)

In order of payoff:

1. **Group commit in `SettlementService`.** Write everything queued as one transaction, with a savepoint per job.
   This turns hundreds of commits into one under load.
2. **Server-Sent Events for the dashboard** instead of 1-second polling.
3. **Serialize each broadcast once**, not once per client, by moving to a simple framed JSON or binary protocol.
4. **Shard by symbol across processes.** Each symbol's book is already drained by one thread at a time, so symbols can be
   split across servers, as long as account holds move to a shared ledger.

## Hosting for free

The Swing client and bots speak raw TCP on port 9090, so the exchange needs a real VM, not a web-only platform.
One small VM runs the whole stack: the exchange server, the bots and the web dashboard with SQLite on local disk.

- **Oracle Cloud Always Free** gives Arm (Ampere A1) VMs at no cost. The allowance was reported cut from 4 OCPUs and
  24 GB RAM to 2 OCPUs and 12 GB in mid-2026, so check the current limits when you sign up. Either is far more
  than TradeCore needs.
- Any **$4 to $6 a month VPS** with 1 GB of RAM also works if you prefer a simpler provider.

Setup on the VM:

```bash
sudo apt install -y openjdk-21-jdk-headless
git clone https://github.com/jayantka/tradecore && cd tradecore
./mvnw -q install -DskipTests
nohup ./mvnw -pl server exec:java -Dexec.args="--port 9090 --db tradecore.db" > server.log 2>&1 &
nohup java -jar web/target/web-0.1.0-SNAPSHOT.jar > web.log 2>&1 &
```

Then open ports 9090 (exchange) and 8080 (dashboard) in the VM's firewall and security list. For anything public,
put the dashboard behind HTTPS (for example Caddy, which gets free certificates automatically). Remember that the
TCP protocol itself is not encrypted, so use demo passwords only.
