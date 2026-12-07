package com.tradecore.server.db;

import com.tradecore.common.model.Trade;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The only writer to the database. Matching and network threads hand work to
 * one settlement thread (SQLite allows a single writer), and each trade settles
 * in one transaction: the trade row, both cash balances, both holdings and both
 * orders' fills commit together or not at all.
 */
public final class SettlementService implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SettlementService.class);

    private final Database database;
    private final TraderDao traders = new TraderDao();
    private final HoldingDao holdings = new HoldingDao();
    private final OrderDao orders = new OrderDao();
    private final TradeDao trades = new TradeDao();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "settlement");
        thread.setDaemon(true);
        return thread;
    });

    public SettlementService(Database database) {
        this.database = database;
    }

    /** Settles one trade atomically. The future fails if the transaction rolled back. */
    public CompletableFuture<Void> settle(Trade trade) {
        return write("settle trade " + trade.tradeId(), c -> {
            long cost = Math.multiplyExact(trade.priceCents(), trade.quantity());
            trades.insert(c, trade);
            traders.addCash(c, trade.buyerId(), -cost);
            traders.addCash(c, trade.sellerId(), cost);
            holdings.addShares(c, trade.buyerId(), trade.symbol(), trade.quantity());
            holdings.addShares(c, trade.sellerId(), trade.symbol(), -trade.quantity());
            orders.addFill(c, trade.buyOrderId(), trade.quantity());
            orders.addFill(c, trade.sellOrderId(), trade.quantity());
            return null;
        });
    }

    /** Stores a newly accepted order (with its signature) as OPEN. */
    public CompletableFuture<Void> recordOrder(OrderRecord order) {
        return write("record order " + order.orderId(), c -> {
            orders.insert(c, order);
            return null;
        });
    }

    /** Marks an open order cancelled or expired. */
    public CompletableFuture<Void> closeOrder(long orderId, OrderRecord.Status status) {
        return write("close order " + orderId, c -> {
            orders.close(c, orderId, status);
            return null;
        });
    }

    /** Creates a trader with starting cash and shares in one transaction. */
    public CompletableFuture<Void> createTrader(TraderRecord trader, Map<String, Long> startingShares) {
        return write("create trader " + trader.traderId(), c -> {
            traders.insert(c, trader);
            for (Map.Entry<String, Long> entry : startingShares.entrySet()) {
                holdings.insert(c, new Holding(trader.traderId(), entry.getKey(), entry.getValue()));
            }
            return null;
        });
    }

    public CompletableFuture<Void> updateTrader(TraderRecord trader) {
        return write("update trader " + trader.traderId(), c -> {
            traders.update(c, trader);
            return null;
        });
    }

    /** Waits until everything queued so far is written. */
    public void flush() {
        CompletableFuture.runAsync(() -> { }, writer).join();
    }

    @Override
    public void close() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(10, TimeUnit.SECONDS)) {
                LOG.warn("Settlement queue did not drain within 10 s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private CompletableFuture<Void> write(String what, Database.SqlWork<Void> work) {
        return CompletableFuture.runAsync(() -> {
            try {
                database.inTransaction(work);
            } catch (SQLException e) {
                LOG.error("Rolled back: {}", what, e);
                throw new CompletionException(e);
            }
        }, writer);
    }
}
