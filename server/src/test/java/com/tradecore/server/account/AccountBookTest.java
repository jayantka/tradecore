package com.tradecore.server.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.exception.InsufficientFundsException;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.server.db.Database;
import com.tradecore.server.db.SettlementService;
import com.tradecore.server.db.TraderRecord;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

class AccountBookTest {

    private final AccountBook book = new AccountBook();

    @Test
    void tradeMovesCashAndShares() throws Exception {
        book.open("alice", 1_000_00, Map.of());
        book.open("bob", 0, Map.of("AAPL", 10L));
        book.applyTrade(new Trade(1, "AAPL", 1, 2, "alice", "bob", 50_00, 4, 0));

        AccountSnapshot alice = book.snapshot("alice").orElseThrow();
        AccountSnapshot bob = book.snapshot("bob").orElseThrow();
        assertEquals(800_00, alice.cashCents());
        assertEquals(4, alice.shares("AAPL"));
        assertEquals(200_00, bob.cashCents());
        assertEquals(6, bob.shares("AAPL"));
    }

    @Test
    @Timeout(20)
    void concurrentOrdersOnDifferentSymbolsNeverHoldMoreCashThanTheAccountHas() throws Exception {
        // $10,000 and 64 buy orders of $1,000 each, from 16 threads at once, as if from 4 symbols' threads.
        book.open("alice", 10_000_00, Map.of());
        String[] symbols = {"AAPL", "MSFT", "NVDA", "TSLA"};
        ExecutorService pool = Executors.newFixedThreadPool(16);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        AtomicLong accepted = new AtomicLong();
        java.util.List<Future<?>> done = new java.util.ArrayList<>();
        for (int i = 1; i <= 64; i++) {
            long id = i;
            done.add(pool.submit(() -> {
                go.await();
                try {
                    book.reserve(new LimitOrder(id, "alice", symbols[(int) id % 4], Side.BUY, 10, 100_00, id), 0);
                    accepted.incrementAndGet();
                } catch (InsufficientFundsException expected) {
                    // the account is out of available cash
                }
                return null;
            }));
        }
        go.countDown();
        for (Future<?> f : done) {
            f.get();
        }
        pool.shutdown();

        AccountSnapshot alice = book.snapshot("alice").orElseThrow();
        assertEquals(10, accepted.get(), "exactly $10,000 / $1,000 orders fit");
        assertEquals(10_000_00, alice.reservedCashCents());
        assertEquals(10_000_00, alice.cashCents(), "holding is not spending");
    }

    @Test
    void rejectedTradeChangesNothing() {
        book.open("alice", 100_00, Map.of());
        book.open("bob", 0, Map.of("AAPL", 10L));
        assertThrows(InsufficientFundsException.class,
                () -> book.applyTrade(new Trade(1, "AAPL", 1, 2, "alice", "bob", 50_00, 3, 0)));
        assertThrows(InsufficientFundsException.class,
                () -> book.applyTrade(new Trade(2, "AAPL", 1, 2, "alice", "bob", 1_00, 11, 0)));
        assertEquals(100_00, book.snapshot("alice").orElseThrow().cashCents());
        assertEquals(10, book.snapshot("bob").orElseThrow().shares("AAPL"));
    }

    @Test
    @Timeout(20)
    void oppositeTradesOnManyThreadsNeitherDeadlockNorLoseMoney() throws Exception {
        String[] traders = {"t0", "t1", "t2", "t3"};
        for (String t : traders) {
            book.open(t, 1_000_000_00L, Map.of("AAPL", 1_000_000L));
        }
        AtomicLong tradeIds = new AtomicLong();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> work = new ArrayList<>();
        for (int thread = 0; thread < 8; thread++) {
            int offset = thread;
            work.add(pool.submit(() -> {
                for (int i = 0; i < 5_000; i++) {
                    String buyer = traders[(i + offset) % 4];
                    String seller = traders[(i + offset + 1 + i % 3) % 4];
                    book.applyTrade(new Trade(tradeIds.incrementAndGet(), "AAPL", 0, 0, buyer, seller, 1_00, 1, 0));
                }
                return null;
            }));
        }
        for (Future<?> f : work) {
            f.get();
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        long totalCash = 0;
        long totalShares = 0;
        for (String t : traders) {
            AccountSnapshot s = book.snapshot(t).orElseThrow();
            totalCash += s.cashCents();
            totalShares += s.shares("AAPL");
        }
        assertEquals(4 * 1_000_000_00L, totalCash, "cash is conserved");
        assertEquals(4 * 1_000_000L, totalShares, "shares are conserved");
    }

    @Test
    void loadsBalancesFromTheDatabase(@TempDir Path dir) throws Exception {
        Database db = Database.open(dir.resolve("accounts.db"));
        try (SettlementService settlement = new SettlementService(db)) {
            settlement.createTrader(new TraderRecord("alice", null, null, null, 250_00, 0), Map.of("MSFT", 3L)).join();
        }
        AccountSnapshot alice = AccountBook.load(db).snapshot("alice").orElseThrow();
        assertEquals(250_00, alice.cashCents());
        assertEquals(3, alice.shares("MSFT"));
    }
}
