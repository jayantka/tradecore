package com.tradecore.server;

import com.tradecore.common.exception.InsufficientFundsException;
import com.tradecore.common.exception.InvalidOrderException;
import com.tradecore.common.exception.MarketClosedException;
import com.tradecore.common.exception.TradeCoreException;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.MarketOrder;
import com.tradecore.common.model.Order;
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
import com.tradecore.server.db.OrderRecord;
import com.tradecore.server.db.SettlementService;
import com.tradecore.server.db.TraderRecord;
import com.tradecore.server.engine.EngineListener;
import com.tradecore.server.engine.MatchingEngine;
import com.tradecore.server.net.ClientConnection;
import com.tradecore.server.net.RequestHandler;
import com.tradecore.server.net.SessionRegistry;
import java.util.Collection;
import java.util.Map;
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
    private static final Pattern TRADER_ID = Pattern.compile("[A-Za-z0-9._-]{1,32}");

    private final ExchangeConfig config;
    private final AccountBook accounts;
    private final SettlementService settlement;
    private final ClearingHouse clearing;
    private final SessionRegistry sessions = new SessionRegistry();
    /** Every order id ever accepted; a reused id is refused. */
    private final Set<Long> usedOrderIds = ConcurrentHashMap.newKeySet();
    /** Orders the engine is still working, by id. */
    private final Map<Long, Order> openOrders = new ConcurrentHashMap<>();
    private final Object registration = new Object();
    private volatile MatchingEngine engine;

    public ExchangeService(ExchangeConfig config, AccountBook accounts, SettlementService settlement,
            Collection<Long> usedOrderIds) {
        this.config = config;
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

    @Override
    public LoginResponse login(ClientConnection connection, LoginRequest request) {
        String traderId = request.username() == null ? "" : request.username().strip();
        if (!TRADER_ID.matcher(traderId).matches()) {
            return LoginResponse.rejected("username must be 1 to 32 letters, digits, '.', '_' or '-'");
        }
        synchronized (registration) {
            if (!accounts.exists(traderId)) {
                register(traderId);
            }
        }
        sessions.add(traderId, connection);
        AccountSnapshot account = accounts.snapshot(traderId).orElseThrow();
        return LoginResponse.accepted(traderId, config.symbols(), account.cashCents(), account.shares());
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

    private void register(String traderId) {
        accounts.open(traderId, config.startingCashCents(), config.startingHoldings());
        settlement.createTrader(new TraderRecord(traderId, null, null, null, config.startingCashCents(),
                System.currentTimeMillis()), config.startingHoldings()).join();
        LOG.info("Registered new trader {}", traderId);
    }

    private void place(ClientConnection connection, PlaceOrderRequest request) {
        Order order = request.order();
        long orderId = order == null ? 0 : order.getOrderId();
        try {
            accept(connection, request);
        } catch (TradeCoreException e) {
            LOG.info("Rejected order {} from {}: {}", orderId, connection.traderId(), e.getMessage());
            connection.send(new OrderAck(orderId, false, e.getMessage()));
            return;
        }
        openOrders.put(orderId, order);
        settlement.recordOrder(OrderRecord.accepted(order, request.signature()));
        connection.send(new OrderAck(orderId, true, "accepted"));
        engine.submit(order);
    }

    /**
     * Every check an order must pass before the exchange takes it. Throws with
     * the reason the client sees; on success the order id is reserved.
     */
    private void accept(ClientConnection connection, PlaceOrderRequest request) throws TradeCoreException {
        Order order = request.order();
        checkWellFormed(order);
        if (!order.getTraderId().equals(connection.traderId())) {
            throw new InvalidOrderException("order is for " + order.getTraderId() + ", you are "
                    + connection.traderId());
        }
        if (!engine.isAvailable()) {
            throw new MarketClosedException("matching engine is not connected");
        }
        if (!usedOrderIds.add(order.getOrderId())) {
            throw new InvalidOrderException("order id " + order.getOrderId() + " was already used");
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
            return;
        }
        sessions.broadcast(new TradeEvent(trade));
    }

    @Override
    public void onQuote(Quote quote) {
        sessions.broadcast(new QuoteEvent(quote));
    }

    @Override
    public void onBook(BookSnapshot book) {
        sessions.broadcast(new BookEvent(book));
    }

    @Override
    public void onOrderClosed(Order order, CloseReason reason) {
        openOrders.remove(order.getOrderId());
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
