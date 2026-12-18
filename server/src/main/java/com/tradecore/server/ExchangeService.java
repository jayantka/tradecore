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
import com.tradecore.common.model.Side;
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
import com.tradecore.common.security.AccountRules;
import com.tradecore.common.security.CredentialCipher;
import com.tradecore.common.security.OrderSignatures;
import com.tradecore.server.account.AccountBook;
import com.tradecore.server.account.AccountSnapshot;
import com.tradecore.server.account.ClearingHouse;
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
import java.security.KeyPair;
import java.security.PublicKey;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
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

    private final ExchangeConfig config;
    /** The exchange's RSA key pair: clients encrypt passwords with the public half. */
    private final KeyPair identity;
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
    /** A lock, not {@code synchronized}: it is held across database I/O on a virtual thread. */
    private final ReentrantLock registration = new ReentrantLock();
    private volatile MatchingEngine engine;

    public ExchangeService(ExchangeConfig config, Database database, AccountBook accounts,
            SettlementService settlement, RiskChecker risk, Collection<Long> usedOrderIds, KeyPair identity) {
        this.config = config;
        this.identity = identity;
        this.database = database;
        this.risk = risk;
        this.accounts = accounts;
        this.settlement = settlement;
        this.clearing = new ClearingHouse(accounts, settlement);
        this.usedOrderIds.addAll(usedOrderIds);
    }

    /** Connects the engine; called once, right after construction. */
    /** Logged-in connections right now. */
    public int connectedClients() {
        return sessions.connectionCount();
    }

    void attach(MatchingEngine matchingEngine) {
        this.engine = matchingEngine;
    }

    public SessionRegistry sessions() {
        return sessions;
    }

    // ---- requests from clients (each on that client's reader thread) ----

    @Override
    public byte[] serverPublicKey() {
        return identity.getPublic().getEncoded();
    }

    /**
     * Logs a trader in, or creates the account, and binds the client's public
     * key to the connection.
     *
     * <p>The password arrives encrypted with this exchange's public key (see
     * {@link CredentialCipher}) and is decrypted here. Error messages say
     * plainly what went wrong, including whether a username exists: trader
     * names are public anyway (the leaderboard shows them), so this gives an
     * attacker nothing, while wrong guesses are still limited by
     * {@link LoginThrottle}.
     */
    @Override
    public LoginResponse login(ClientConnection connection, LoginRequest request) {
        LoginRequest.Mode mode = request.mode();
        String traderId = request.username() == null ? "" : request.username().strip();
        if (traderId.isEmpty()) {
            return LoginResponse.rejected("Enter your username.");
        }
        if (mode == LoginRequest.Mode.CREATE_ACCOUNT) {
            String problem = AccountRules.usernameProblem(traderId);
            if (problem != null) {
                return LoginResponse.rejected(problem);
            }
        } else if (!TRADER_ID.matcher(traderId).matches()) {
            return LoginResponse.rejected("Usernames are 1 to 32 letters, numbers, '.', '_' or '-'.");
        }
        PublicKey key;
        try {
            key = OrderSignatures.decodePublicKey(request.publicKey());
        } catch (GeneralSecurityException e) {
            return LoginResponse.rejected("A valid RSA public key is required to sign orders.");
        }
        char[] password;
        try {
            password = CredentialCipher.open(request.password(), identity.getPrivate(), connection.nonce());
        } catch (GeneralSecurityException e) {
            LOG.warn("Client {} sent a password that could not be decrypted: {}", connection.id(), e.getMessage());
            return LoginResponse.rejected("Your password could not be decrypted. Make sure your client is up to date.");
        }
        boolean created = false;
        try {
            if (password.length == 0) {
                return LoginResponse.rejected("Enter your password.");
            }
            if (throttle.isLocked(traderId)) {
                return LoginResponse.rejected(lockedMessage(traderId));
            }
            // Hashing is deliberately slow, so existing traders are checked outside the
            // registration lock and logins do not queue behind each other.
            Optional<TraderRecord> existing = database.read(c -> traders.findById(c, traderId));
            if (existing.isPresent() && mode == LoginRequest.Mode.CREATE_ACCOUNT) {
                return LoginResponse.rejected("The username " + traderId + " is taken. Choose another, or sign in.");
            }
            if (existing.isEmpty()) {
                if (mode == LoginRequest.Mode.SIGN_IN) {
                    return LoginResponse.rejected("There is no account named " + traderId
                            + ". Check the spelling, or create an account.");
                }
                List<AccountRules.PasswordRule> unmet = AccountRules.unmet(traderId, password);
                if (!unmet.isEmpty()) {
                    return LoginResponse.rejected("Choose a stronger password. It needs: " + unmet.stream()
                            .map(r -> r.description().toLowerCase(Locale.ROOT))
                            .collect(Collectors.joining(", ")) + ".");
                }
                registration.lock();
                try {
                    existing = database.read(c -> traders.findById(c, traderId));
                    if (existing.isEmpty()) {
                        register(traderId, password, key);
                        created = true;
                    } else if (mode == LoginRequest.Mode.CREATE_ACCOUNT) {
                        return LoginResponse.rejected("The username " + traderId + " is taken. Choose another, "
                                + "or sign in.");
                    }
                } finally {
                    registration.unlock();
                }
            }
            if (existing.isPresent() && !authenticate(existing.get(), password, key)) {
                throttle.recordFailure(traderId);
                LOG.warn("Failed login for {} from client {}", traderId, connection.id());
                if (throttle.isLocked(traderId)) {
                    return LoginResponse.rejected(lockedMessage(traderId));
                }
                int left = throttle.attemptsLeft(traderId);
                return LoginResponse.rejected("Wrong password for " + traderId + ". " + left
                        + (left == 1 ? " try" : " tries") + " left before a one-minute lock.");
            }
        } catch (SQLException e) {
            LOG.error("Login for {} failed", traderId, e);
            return LoginResponse.rejected("The exchange database is unavailable. Try again shortly.");
        } finally {
            Arrays.fill(password, '\0');
        }
        throttle.recordSuccess(traderId);
        connection.setSigningKey(key);
        sessions.add(traderId, connection);
        AccountSnapshot account = accounts.snapshot(traderId).orElseThrow();
        return LoginResponse.accepted(traderId, config.symbols(), account.cashCents(), account.shares(), created);
    }

    private String lockedMessage(String traderId) {
        return "Too many wrong passwords for " + traderId + ". Try again in " + throttle.secondsLeft(traderId)
                + " seconds.";
    }

    /**
     * Verifies the password, upgrades an old-format or under-strength hash, and
     * stores the login's public key if it is new.
     */
    private boolean authenticate(TraderRecord trader, char[] password, PublicKey key) {
        TraderRecord updated = trader;
        if (trader.passwordHash() == null) {
            // Created before passwords were required: the first password used becomes the password.
            byte[] salt = hasher.newSalt();
            updated = new TraderRecord(trader.traderId(), salt, hasher.hash(password, salt), trader.publicKey(),
                    trader.cashCents(), trader.createdMillis());
        } else if (!hasher.matches(password, trader.passwordSalt(), trader.passwordHash())) {
            return false;
        } else if (hasher.needsRehash(trader.passwordHash())) {
            byte[] salt = hasher.newSalt();
            updated = new TraderRecord(trader.traderId(), salt, hasher.hash(password, salt), trader.publicKey(),
                    trader.cashCents(), trader.createdMillis());
            LOG.info("Upgraded password hash for {} to the current number of rounds", trader.traderId());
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
        Order working;
        try {
            working = accept(connection, request);
        } catch (TradeCoreException e) {
            AUDIT.info("REJECTED order={} trader={} reason=\"{}\" ({})", orderId, connection.traderId(),
                    e.getMessage(), e.getClass().getSimpleName());
            connection.send(new OrderAck(orderId, false, e.getMessage()));
            return;
        }
        openOrders.put(orderId, working);
        // Durable before acknowledged: once the client hears "accepted", a crash cannot lose the order.
        try {
            settlement.recordOrder(OrderRecord.accepted(order, request.signature())).join();
        } catch (CompletionException e) {
            openOrders.remove(orderId);
            accounts.release(orderId);
            AUDIT.info("REJECTED order={} trader={} reason=\"database write failed\"", orderId, connection.traderId());
            connection.send(new OrderAck(orderId, false, "exchange database unavailable; order not taken"));
            return;
        }
        AUDIT.info("ACCEPTED {} trader={}", working, order.getTraderId());
        connection.send(new OrderAck(orderId, true, "accepted"));
        engine.submit(working);
    }

    /**
     * Puts limit orders that were open when the server last stopped back on the
     * book, oldest first so they keep their time priority, holding their funds
     * again. Call once at start-up, before clients connect.
     *
     * @return ids of orders that could not be restored (unknown trader or symbol,
     *         or funds no longer there); the caller marks them expired
     */
    List<Long> restore(List<LimitOrder> orders) {
        List<Long> dropped = new ArrayList<>();
        for (LimitOrder order : orders) {
            if (!config.isListed(order.getSymbol())) {
                dropped.add(order.getOrderId());
                continue;
            }
            try {
                accounts.reserve(order, 0);
            } catch (InsufficientFundsException | IllegalArgumentException e) {
                LOG.warn("Could not restore order {}: {}", order.getOrderId(), e.getMessage());
                dropped.add(order.getOrderId());
                continue;
            }
            usedOrderIds.add(order.getOrderId());
            openOrders.put(order.getOrderId(), order);
            AUDIT.info("RESTORED {} trader={}", order, order.getTraderId());
            engine.submit(order);
        }
        return dropped;
    }

    /**
     * Every check an order must pass before the exchange takes it: well formed,
     * the sender's own, correctly signed, market open, within risk limits, a
     * fresh id, and affordable. Throws with the reason the client sees; on
     * success the id is used and the order's cash or shares are held.
     *
     * @return the order to hand the engine (a market buy gets a price cap)
     */
    private Order accept(ClientConnection connection, PlaceOrderRequest request) throws TradeCoreException {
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
        long marketBuyCap;
        try {
            marketBuyCap = risk.reserve(order);
        } catch (InsufficientFundsException e) {
            usedOrderIds.remove(order.getOrderId()); // never recorded, so the id may be used again
            throw e;
        }
        // A market buy holds cash at the cap, so it must never fill above it (see MarketOrder).
        if (order instanceof MarketOrder market && order.getSide() == Side.BUY && marketBuyCap > 0) {
            return market.withProtection(marketBuyCap);
        }
        return order;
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
