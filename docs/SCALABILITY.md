# Scalability and hosting

This file covers how far TradeCore can scale, what we changed to make it handle more symbols and clients, and how
it could be hosted cheaply.

## Where the time goes

The matching engine itself is fast (see the measurements below), so it isn't what limits the exchange. For each
order, the slower steps are:

1. **Saving the order to SQLite.** Every accepted order is committed before the client gets a reply, which is
   what lets the server recover open orders after a crash. SQLite runs in WAL mode with `synchronous=NORMAL`, so
   a commit doesn't wait for the disk. If the server process crashes nothing is lost, and only an operating
   system crash or a power cut could lose the last few commits. This is still the slowest step, but it handles
   hundreds of orders per second, which is plenty for our use.
2. **Checking the RSA signature.** One `SHA256withRSA` check per order, which takes a fraction of a millisecond.
3. **Sending updates.** Every trade, quote and order book update is sent to each connected client.

For a class demo with a few people and the bots, there is a lot of room to spare.

## More symbols

To list more stocks, start the server with `--symbols FILE`, a CSV file of `SYMBOL,PRICE` lines.
`data/symbols.csv` has 20. Nothing else has to be set up, because the client, the bots and the dashboard all get
the list of symbols from the server when they sign in.

These are the changes that keep a longer list cheap:

- **Symbols share a fixed pool of matching threads**, one per CPU core by default (`--matcher-threads N` changes
  it). Each symbol has a mailbox that only one pool thread works on at a time, so the order books still don't need
  locks and different symbols can still be matched in parallel, but adding symbols doesn't add threads.
- **Client connections use virtual threads**, so each client's reader and writer don't need their own operating
  system thread.
- **Quiet symbols are sent once a second instead of every 250 ms.** Before this change, the server sent every
  symbol's quote and order book to every client four times a second, even when nothing had changed. With 20
  symbols and about 40 bot connections, that was most of the network traffic. A book that has changed is still
  sent at the next 250 ms update.
- **The ticker row on the dashboard scrolls sideways**, so a long list of symbols doesn't push the chart off the
  screen.

In practice the demo bots are the limit, not the exchange, because the client starts two bot connections for
every symbol. With 100 or more symbols it makes sense to start the client with `--no-bots` and run only a few
bots.

## One thread per symbol compared with a shared pool

Our first engine gave every symbol its own matching thread. This worked fine with four stocks, but our professor
pointed out that it wouldn't scale to many symbols, since each one added a thread, and that the number of threads
couldn't be tuned. Rohith replaced it with the shared pool described above. We measured both versions with the same order flow (4
threads sending 400,000 random limit orders) on a 15-core Mac with Java 21:

| Listed symbols | Before: engine threads | Before: orders/s | After: engine threads | After: orders/s |
|---|---|---|---|---|
| 4 | 5 | 899,000 | 5 | 874,000 |
| 100 | 104 | 602,000 | 16 | 1,150,000 |
| 1,000 | 1,005 | 67,000 | 16 | 1,726,000 |

"Engine threads" counts the matching threads plus the thread that publishes market data. With four symbols the
two versions are about the same. With hundreds of threads, the operating system spends most of its time switching
between them, which is why the old version slowed down so much at 1,000 symbols. The pool keeps about one busy
thread per core, and each thread handles up to 64 orders for a symbol before moving to the next one.

When we run the server with `data/symbols.csv` (20 symbols) and all the demo bots (43 connections), it has 15
matching threads, 15 carrier threads for the virtual threads (`ForkJoinPool-1-worker`) and the JVM's own
threads. There is no extra thread per client or per symbol. Typing `status` in the server terminal shows this:

```
market is open
matching: 15 shared threads for 20 symbols; 0 orders queued, 393 handled
busiest: META 24, AMZN 22, INTC 22
clients: 43 signed in (on virtual threads); 45 platform threads in the JVM
```

## Other things that help with load

- **A slow client can't hold up the exchange.** Each client has an outgoing message queue with a fixed size, and
  a client that falls too far behind is disconnected.
- **The dashboard only refreshes while its browser tab is visible**, so tabs left open in the background don't
  put load on the web server or the database.
- **Password checks happen outside the registration lock.** Hashing a password takes a while on purpose, so
  signing in existing traders doesn't wait on that lock. Only creating a new account takes it.

## What we would do to scale further

- **Commit orders to the database in batches** instead of one at a time, since the SQLite write is the slowest
  step for each order.
- **Push updates to the dashboard** (for example with server-sent events) instead of having the browser ask for
  new data every second.
- **Split symbols across several exchange servers**, since each symbol's book is independent. Each server would
  need its own database, and clients would connect to the right server for each symbol.

## Hosting

The Swing client and the bots connect over plain TCP on port 9090, so the exchange needs a real virtual machine,
not a hosting service that only supports websites. One small VM can run everything: the exchange server, the bots
and the web dashboard, with SQLite on the VM's disk.

- **Oracle Cloud Always Free** offers Arm (Ampere A1) VMs at no cost. The free allowance was reportedly reduced
  in 2026, so the current limits should be checked when signing up, but even the smaller allowance is much more
  than TradeCore needs.
- Any small VPS with 1 GB of RAM, which usually costs around $4 to $6 a month, also works.

Setting it up on the VM:

```bash
sudo apt install -y openjdk-21-jdk-headless
git clone https://github.com/jayantka/tradecore && cd tradecore
./mvnw -q install -DskipTests
nohup ./mvnw -pl server exec:java -Dexec.args="--port 9090 --db tradecore.db" > server.log 2>&1 &
nohup java -jar web/target/web-0.1.0-SNAPSHOT.jar > web.log 2>&1 &
```

After that, ports 9090 (exchange) and 8080 (dashboard) have to be opened in the VM's firewall. If the dashboard is
public, it should be put behind HTTPS (Caddy, for example, gets free certificates automatically). The password is
encrypted when signing in, but the order and market traffic after that is not, so anyone using a public server
should use a password they don't use anywhere else.
