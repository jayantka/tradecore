package com.tradecore.server;

import com.tradecore.common.exception.InsufficientFundsException;
import com.tradecore.common.exception.InvalidOrderException;
import com.tradecore.common.exception.MarketClosedException;
import com.tradecore.common.exception.TradeCoreException;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Prices;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.BookEvent;
import com.tradecore.common.protocol.CancelOrderRequest;
import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.LoginResponse;
import com.tradecore.common.protocol.Message;
import com.tradecore.common.protocol.OrderAck;
import com.tradecore.common.protocol.PlaceOrderRequest;
import com.tradecore.common.protocol.QuoteEvent;
import com.tradecore.common.protocol.TradeEvent;
import com.tradecore.server.account.AccountBook;
import com.tradecore.server.account.AccountSnapshot;
import com.tradecore.server.account.ClearingHouse;
import com.tradecore.common.security.OrderSignatures;
import com.tradecore.server.db.Database;
import com.tradecore.server.db.OrderRecord;
import com.tradecore.server.db.SettlementService;
import com.tradecore.server.db.TraderDao;
import com.tradecore.server.db.TraderRecord;
import com.tradecore.server.engine.EngineListener;
import com.tradecore.server.engine.MatchingEngine;
import com.tradecore.server.net.ClientConnection;
import com.tradecore.server.net.RequestHandler;
import com.tradecore.server.net.SessionRegistry;
import com.tradecore.server.risk.RiskChecker;
import com.tradecore.server.security.LoginThrottle;
import com.tradecore.server.security.PasswordHasher;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The exchange's protocol handling: logs traders in, checks and acknowledges
 * their orders before handing them to the matching engine, settles the
 * engine's trades and broadcasts market data to every client.
 */
public final class ExchangeService implements RequestHandler, EngineListener {

    private static final Logger LOG = LoggerFactory.getLogger(ExchangeService.class);
    /** Audit trail of every order decision and trade; log4j2.xml routes it to logs/trade-audit.log. */
    private static final Logger AUDIT = LoggerFactory.getLogger("TRADE_AUDIT");
    private static final Pattern TRADER_ID = Pattern.compile("[A-Za-z0-9._-]{1,32}");
    static final int MIN_PASSWORD_LENGTH = 4;

    private final ExchangeConfig config;
    private final Database database;
    private final TraderDao traders = new TraderDao();
    private final PasswordHasher hasher = new PasswordHasher();
    private final LoginThrottle throttle = new LoginThrottle();
    private final AccountBook accounts;
    private final SettlementService settlement;
    private final ClearingHouse clearing;
    private final RiskChecker risk;
    private final SessionRegistry sessions = new SessionRegistry();
    /** Every order id ever accepted; a reused id is refused. */
    private final Set<Long> usedOrderIds = ConcurrentHashMap.newKeySet();
    /** Orders the engine is still working, by id. */
    private final Map<Long, Order> openOrders = new ConcurrentHashMap<>();
    private final Object registration = new Object();
    private volatile MatchingEngine engine;

    public ExchangeService(ExchangeConfig config, Database database, AccountBook accounts,
            SettlementService settlement, RiskChecker risk, Collection<Long> usedOrderIds) {
        this.config = config;
        this.database = database;
        this.risk = risk;
        this.accounts = accounts;
        this.settlement = settlement;
        this.clearing = new ClearingHouse(accounts, settlement);
        this.usedOrderIds.addAll(usedOrderIds);
    }

    /** Connects the engine; called once, right after construction. */
    void attach(MatchingEngine matchingEngine) {
        this.engine = matchingEngine;
    }

    public SessionRegistry sessions() {
        return sessions;
    }

    // ---- requests from clients (each on that client's reader thread) ----

    /**
     * Checks the password (registering the trader on first login) and binds the
     * client's public key to the connection. Unknown user and wrong password get
     * the same answer, so a failed login does not reveal which names exist.
     */
    @Override
    public LoginResponse login(ClientConnection connection, LoginRequest request) {
        String traderId = request.username() == null ? "" : request.username().strip();
        if (!TRADER_ID.matcher(traderId).matches()) {
            return LoginResponse.rejected("username must be 1 to 32 letters, digits, '.', '_' or '-'");
        }
        char[] password = request.password() == null ? new char[0] : request.password().toCharArray();
        if (password.length < MIN_PASSWORD_LENGTH) {
            return LoginResponse.rejected("password must be at least " + MIN_PASSWORD_LENGTH + " characters");
        }
        PublicKey key;
        try {
            key = OrderSignatures.decodePublicKey(request.publicKey());
        } catch (GeneralSecurityException e) {
            return LoginResponse.rejected("a valid RSA public key is required to sign orders");
        }
        if (throttle.isLocked(traderId)) {
            return LoginResponse.rejected("too many failed logins; try again in a minute");
        }
        try {
            synchronized (registration) {
                Optional<TraderRecord> existing = database.read(c -> traders.findById(c, traderId));
                if (existing.isEmpty()) {
                    register(traderId, password, key);
                } else if (!authenticate(existing.get(), password, key)) {
                    throttle.recordFailure(traderId);
                    LOG.warn("Failed login for {} from client {}", traderId, connection.id());
                    return LoginResponse.rejected("wrong username or password");
                }
            }
        } catch (SQLException e) {
            LOG.error("Login for {} failed", traderId, e);
            return LoginResponse.rejected("exchange database unavailable");
        } finally {
            Arrays.fill(password, '\0');
        }
        throttle.recordSuccess(traderId);
        connection.setSigningKey(key);
        sessions.add(traderId, connection);
        AccountSnapshot account = accounts.snapshot(traderId).orElseThrow();
        return LoginResponse.accepted(traderId, config.symbols(), account.cashCents(), account.shares());
    }

    /** Verifies the password and stores the login's public key if it is new. Caller holds the registration lock. */
    private boolean authenticate(TraderRecord trader, char[] password, PublicKey key) {
        TraderRecord updated = trader;
        if (trader.passwordHash() == null) {
            // Created before passwords were required: the first password used becomes the password.
            byte[] salt = hasher.newSalt();
            updated = new TraderRecord(trader.traderId(), salt, hasher.hash(password, salt), trader.publicKey(),
                    trader.cashCents(), trader.createdMillis());
        } else if (!hasher.matches(password, trader.passwordSalt(), trader.passwordHash())) {
            return false;
        }
        byte[] encodedKey = key.getEncoded();
        if (!Arrays.equals(updated.publicKey(), encodedKey)) {
            if (updated.publicKey() != null) {
                LOG.info("Trader {} logged in with a new signing key; replacing the old one", trader.traderId());
            }
            updated = updated.withPublicKey(encodedKey);
        }
        if (updated != trader) {
            settlement.updateTrader(updated).join();
        }
        return true;
    }

    @Override
    public void handle(ClientConnection connection, Message message) {
        switch (message) {
            case PlaceOrderRequest request -> place(connection, request);
            case CancelOrderRequest request -> cancel(connection, request);
            default -> LOG.warn("Client {} sent unexpected {}", connection.id(), message.getClass().getSimpleName());
        }
    }

    @Override
    public void disconnected(ClientConnection connection) {
        // Resting orders stay on the book after a disconnect, as on a real exchange.
        sessions.remove(connection);
    }

    private void register(String traderId, char[] password, PublicKey key) {
        byte[] salt = hasher.newSalt();
        TraderRecord trader = new TraderRecord(traderId, salt, hasher.hash(password, salt), key.getEncoded(),
                config.startingCashCents(), System.currentTimeMillis());
        settlement.createTrader(trader, config.startingHoldings()).join();
        accounts.open(traderId, config.startingCashCents(), config.startingHoldings());
        LOG.info("Registered new trader {}", traderId);
    }

    private void place(ClientConnection connection, PlaceOrderRequest request) {
        Order order = request.order();
        long orderId = order == null ? 0 : order.getOrderId();
        try {
            accept(connection, request);
        } catch (TradeCoreException e) {
            AUDIT.info("REJECTED order={} trader={} reason=\"{}\" ({})", orderId, connection.traderId(),
                    e.getMessage(), e.getClass().getSimpleName());
            connection.send(new OrderAck(orderId, false, e.getMessage()));
            return;
        }
        AUDIT.info("ACCEPTED {} trader={}", order, order.getTraderId());
        openOrders.put(orderId, order);
        settlement.recordOrder(OrderRecord.accepted(order, request.signature()));
        connection.send(new OrderAck(orderId, true, "accepted"));
        engine.submit(order);
    }

    /**
     * Every check an order must pass before the exchange takes it: well formed,
     * the sender's own, correctly signed, market open, within risk limits, a
     * fresh id, and affordable. Throws with the reason the client sees; on
     * success the id is used and the order's cash or shares are held.
     */
    private void accept(ClientConnection connection, PlaceOrderRequest request) throws TradeCoreException {
        Order order = request.order();
        checkWellFormed(order);
        if (!order.getTraderId().equals(connection.traderId())) {
            throw new InvalidOrderException("order is for " + order.getTraderId() + ", you are "
                    + connection.traderId());
        }
        if (!OrderSignatures.verify(order, request.signature(), connection.signingKey())) {
            throw new InvalidOrderException("order signature does not verify");
        }
        if (!engine.isAvailable()) {
            throw new MarketClosedException("matching engine is not connected");
        }
        risk.checkOrder(order);
        if (!usedOrderIds.add(order.getOrderId())) {
            throw new InvalidOrderException("order id " + order.getOrderId() + " was already used");
        }
        try {
            risk.reserve(order);
        } catch (InsufficientFundsException e) {
            usedOrderIds.remove(order.getOrderId()); // never recorded, so the id may be used again
            throw e;
        }
    }

    /**
     * Deserialization does not run constructors, so an order off the wire may
     * break the invariants {@link Order}'s constructor enforces. Check them again.
     */
    private static void checkWellFormed(Order order) throws InvalidOrderException {
        if (order == null) {
            throw new InvalidOrderException("no order");
        }
        if (!(order instanceof LimitOrder) && !(order instanceof MarketOrder)) {
            throw new InvalidOrderException("unknown order type");
        }
        if (order.getOrderId() <= 0) {
            throw new InvalidOrderException("order id must be positive");
        }
        if (order.getTraderId() == null || order.getSymbol() == null || order.getSide() == null) {
            throw new InvalidOrderException("order is missing trader, symbol or side");
        }
        if (order.getQuantity() <= 0) {
            throw new InvalidOrderException("quantity must be positive");
        }
        if (order.getFilledQuantity() != 0) {
            throw new InvalidOrderException("a new order cannot be partly filled");
        }
        if (order instanceof LimitOrder limit && limit.getLimitPriceCents() <= 0) {
            throw new InvalidOrderException("limit price must be positive");
        }
    }

    private void cancel(ClientConnection connection, CancelOrderRequest request) {
        Order order = openOrders.get(request.orderId());
        if (order == null || !order.getTraderId().equals(connection.traderId())) {
            connection.send(new OrderAck(request.orderId(), false, "order is not open"));
            return;
        }
        engine.cancel(connection.traderId(), order.getSymbol(), order.getOrderId());
    }

    // ---- events from the matching engine (any engine thread) ----

    @Override
    public void onTrade(Trade trade) {
        try {
            clearing.clear(trade);
        } catch (InsufficientFundsException e) {
            // Not broadcast: a trade that cannot settle never happened for the clients.
            LOG.error("Trade {} not settled and not published: {}", trade.tradeId(), e.getMessage());
            AUDIT.error("UNSETTLED trade={} reason=\"{}\"", trade.tradeId(), e.getMessage());
            return;
        }
        risk.onTrade(trade);
        AUDIT.info("TRADE id={} {} qty={} price={} buyer={} (order {}) seller={} (order {})", trade.tradeId(),
                trade.symbol(), trade.quantity(), Prices.format(trade.priceCents()),
                trade.buyerId(), trade.buyOrderId(), trade.sellerId(), trade.sellOrderId());
        sessions.broadcast(new TradeEvent(trade));
    }

    /**
     * Broadcasts a quote, stamped with the time it is sent. The engine stamps a
     * quote with the time its book last changed and re-publishes it every 250 ms,
     * so on a quiet book the stamp would stay old and clients that skip stale
     * quotes (the bots skip anything over 2 s) would never act. Before a
     * symbol's first trade the engine's last price is 0; the reference price is
     * sent instead, so clients and bots have a price to start from.
     */
    @Override
    public void onQuote(Quote quote) {
        long last = quote.lastPriceCents() > 0 ? quote.lastPriceCents() : risk.lastPriceCents(quote.symbol());
        sessions.broadcast(new QuoteEvent(new Quote(quote.symbol(), quote.bestBidCents(), quote.bestAskCents(), last,
                quote.volume(), System.currentTimeMillis())));
    }

    @Override
    public void onBook(BookSnapshot book) {
        sessions.broadcast(new BookEvent(book));
    }

    @Override
    public void onOrderClosed(Order order, CloseReason reason) {
        openOrders.remove(order.getOrderId());
        accounts.release(order.getOrderId());
        AUDIT.info("CLOSED order={} trader={} reason={} filled={}/{}", order.getOrderId(), order.getTraderId(),
                reason, order.getFilledQuantity(), order.getQuantity());
        switch (reason) {
            case FILLED -> { }
            case CANCELLED -> {
                settlement.closeOrder(order.getOrderId(), OrderRecord.Status.CANCELLED);
                sessions.sendTo(order.getTraderId(), new OrderAck(order.getOrderId(), true, "cancelled"));
            }
            case EXPIRED -> {
                settlement.closeOrder(order.getOrderId(), OrderRecord.Status.EXPIRED);
                sessions.sendTo(order.getTraderId(), new OrderAck(order.getOrderId(), false,
                        "no liquidity; " + order.getRemainingQuantity() + " unfilled shares expired"));
            }
        }
    }

    @Override
    public void onCancelRejected(String traderId, long orderId, String reason) {
        sessions.sendTo(traderId, new OrderAck(orderId, false, reason));
    }
}
