package com.tradecore.server;

import com.tradecore.server.account.AccountBook;
import com.tradecore.server.db.Database;
import com.tradecore.server.db.OrderDao;
import com.tradecore.server.db.SettlementService;
import com.tradecore.server.db.TradeDao;
import com.tradecore.server.engine.MatchingEngine;
import com.tradecore.server.engine.OfflineEngine;
import com.tradecore.server.net.SocketListener;
import java.io.IOException;
import java.sql.SQLException;
import java.util.List;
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

    private ExchangeServer(SettlementService settlement, MatchingEngine engine, SocketListener listener,
            ExchangeService service) {
        this.settlement = settlement;
        this.engine = engine;
        this.listener = listener;
        this.service = service;
    }

    /** Opens the database, loads accounts, starts the engine and begins listening. */
    public static ExchangeServer start(ExchangeConfig config, MatchingEngine.Factory engines)
            throws IOException, SQLException {
        Database database = Database.open(config.databaseFile());
        AccountBook accounts = AccountBook.load(database);
        List<Long> usedOrderIds = database.read(new OrderDao()::findAllIds);
        long nextTradeId = database.read(new TradeDao()::maxTradeId) + 1;

        SettlementService settlement = new SettlementService(database);
        ExchangeService service = new ExchangeService(config, database, accounts, settlement, usedOrderIds);
        MatchingEngine engine = engines.create(service, config.symbols(), nextTradeId);
        service.attach(engine);
        SocketListener listener = new SocketListener(config.port(), service);
        return new ExchangeServer(settlement, engine, listener, service);
    }

    public int port() {
        return listener.port();
    }

    ExchangeService service() {
        return service;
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
        // Swap in the engine module's adapter here once it lands.
        MatchingEngine.Factory engines = (listener, symbols, nextTradeId) -> new OfflineEngine();
        ExchangeServer server = start(config, engines);
        Runtime.getRuntime().addShutdownHook(new Thread(server::close, "shutdown"));
        LOG.info("TradeCore exchange listening on port {}, symbols {}", server.port(), config.symbols());
    }
}
