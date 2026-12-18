package com.tradecore.server;

import com.tradecore.server.account.AccountBook;
import com.tradecore.server.db.Database;
import com.tradecore.server.db.OrderDao;
import com.tradecore.server.db.OrderRecord;
import com.tradecore.server.db.OrderRecovery;
import com.tradecore.server.db.SettlementService;
import com.tradecore.server.db.TradeDao;
import com.tradecore.server.engine.EngineAdapter;
import com.tradecore.server.engine.MatchingEngine;
import com.tradecore.server.net.SocketListener;
import com.tradecore.server.risk.AdminConsole;
import com.tradecore.server.risk.MarketHours;
import com.tradecore.server.risk.RiskChecker;
import com.tradecore.server.risk.RiskLimits;
import com.tradecore.server.security.ServerIdentity;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.security.KeyPair;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The exchange server: database, accounts, protocol handling, matching engine
 * and the TCP listener, started together and stopped together.
 *
 * <p>Usage: {@code ExchangeServer [--port N] [--db FILE]}.
 */
public final class ExchangeServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ExchangeServer.class);

    private final SettlementService settlement;
    private final MatchingEngine engine;
    private final SocketListener listener;
    private final ExchangeService service;
    private final MarketHours hours;

    private ExchangeServer(SettlementService settlement, MatchingEngine engine, SocketListener listener,
            ExchangeService service, MarketHours hours) {
        this.hours = hours;
        this.settlement = settlement;
        this.engine = engine;
        this.listener = listener;
        this.service = service;
    }

    /** Opens the database, loads accounts, starts the engine and begins listening. */
    public static ExchangeServer start(ExchangeConfig config, MatchingEngine.Factory engines)
            throws IOException, SQLException {
        return start(config, RiskLimits.defaults(), engines);
    }

    public static ExchangeServer start(ExchangeConfig config, RiskLimits limits, MatchingEngine.Factory engines)
            throws IOException, SQLException {
        Database database = Database.open(config.databaseFile());
        OrderDao orderDao = new OrderDao();
        OrderRecovery.Plan recovery = OrderRecovery.plan(database.read(orderDao::findOpen), config.symbols());
        expire(database, recovery.expire());
        AccountBook accounts = AccountBook.load(database);
        MarketHours hours = new MarketHours(true);
        // Start the price band from the last trade, not the reference price, so a restart does not jump it.
        Map<String, Long> prices = new LinkedHashMap<>(config.referencePricesCents());
        database.read(new TradeDao()::lastPrices).forEach((symbol, price) -> prices.computeIfPresent(symbol,
                (s, reference) -> price));
        RiskChecker risk = new RiskChecker(limits, hours, accounts, prices);
        List<Long> usedOrderIds = database.read(new OrderDao()::findAllIds);
        long nextTradeId = database.read(new TradeDao()::maxTradeId) + 1;

        SettlementService settlement = new SettlementService(database);
        // Kept next to the database, so the fingerprint clients remember stays the same across restarts.
        KeyPair identity = ServerIdentity.loadOrCreate(config.databaseFile().resolveSibling("tradecore-server.key"));
        ExchangeService service = new ExchangeService(config, database, accounts, settlement, risk, usedOrderIds,
                identity);
        MatchingEngine engine = engines.create(service, config.symbols(), nextTradeId);
        service.attach(engine);
        List<Long> dropped = service.restore(recovery.restore());
        expire(database, dropped);
        if (!recovery.restore().isEmpty() || !recovery.expire().isEmpty()) {
            LOG.info("Recovered {} open orders from the last run; expired {}",
                    recovery.restore().size() - dropped.size(), recovery.expire().size() + dropped.size());
        }
        SocketListener listener = new SocketListener(config.port(), service);
        return new ExchangeServer(settlement, engine, listener, service, hours);
    }

    private static void expire(Database database, List<Long> orderIds) throws SQLException {
        if (orderIds.isEmpty()) {
            return;
        }
        OrderDao orders = new OrderDao();
        database.inTransaction(c -> {
            for (long id : orderIds) {
                orders.close(c, id, OrderRecord.Status.EXPIRED);
            }
            return null;
        });
    }

    public int port() {
        return listener.port();
    }

    ExchangeService service() {
        return service;
    }

    public MarketHours marketHours() {
        return hours;
    }

    /**
     * Threads and load for the operator's {@code status} command. Platform
     * threads are the operating system threads; client connections run on
     * virtual threads, which this count leaves out.
     */
    public String status() {
        String matching = engine.status();
        int platformThreads = ManagementFactory.getThreadMXBean().getThreadCount();
        String clients = String.format("clients: %d signed in (on virtual threads); %d platform threads in the JVM",
                service.connectedClients(), platformThreads);
        return matching.isEmpty() ? clients : matching + System.lineSeparator() + clients;
    }

    /** Stops accepting, disconnects clients, stops the engine, then drains the settlement queue. */
    @Override
    public void close() {
        listener.close();
        engine.close();
        settlement.close();
        LOG.info("Exchange server stopped");
    }

    public static void main(String[] args) throws Exception {
        ExchangeConfig config = ExchangeConfig.fromArgs(args);
        ExchangeServer server = start(config, (listener, symbols, nextTradeId) ->
                new EngineAdapter(listener, symbols, nextTradeId, config.matcherThreads()));
        Runtime.getRuntime().addShutdownHook(new Thread(server::close, "shutdown"));
        LOG.info("TradeCore exchange listening on port {}, symbols {}", server.port(), config.symbols());
        new AdminConsole(server.marketHours(), System.out, server::status).start(System.in);
        LOG.info("Type 'close' to stop taking orders, 'open' to resume, 'status' to check");
    }
}
