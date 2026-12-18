# Scalability and low-cost hosting

## Where the limits are

Measured on a 2-core cloud VM (December 2026), Java 21:

| Component | Throughput | Notes |
|---|---|---|
| `OrderBook.match`, one thread | about 2.8 million orders/s | `TreeMap` levels plus `ArrayDeque` FIFO |
| `MatchingEngine`, 4 symbols | about 245,000 orders/s | Includes the queue hand-off to each symbol's thread |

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

- **Each symbol has its own matching thread**, which owns its book, so books need no locks and symbols match in
  parallel. The threads sleep on their queues when there is nothing to do.
- **Quiet symbols are re-published once a second instead of every 250 ms.** Market data used to send every
  symbol's quote and book to every client 4 times a second whether or not anything changed. With 20 symbols and
  40 bot connections, that is most of the traffic. A changed book still goes out on the next 250 ms tick.
- **The dashboard's ticker row scrolls sideways**, so a long list does not push the chart off the screen.

The practical limit is the demo bots, not the exchange: two bot connections per symbol. For 100+ symbols, start
the client with `--no-bots` and run a few bots of your own.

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
4. **Shard by symbol across processes.** Each symbol's book is already owned by one thread, so symbols can be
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
