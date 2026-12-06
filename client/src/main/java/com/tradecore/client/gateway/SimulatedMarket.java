package com.tradecore.client.gateway;

import com.tradecore.common.gateway.ExchangeGateway;
import com.tradecore.common.marketdata.BookListener;
import com.tradecore.common.marketdata.QuoteListener;
import com.tradecore.common.marketdata.TradeListener;
import com.tradecore.common.model.BookLevel;
import com.tradecore.common.model.BookSnapshot;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.OrderAck;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * A fake market for building and demoing without the real server. Prices
 * follow a random walk and synthetic traders print trades. Any number of
 * traders (the user, bots) connect through {@link #newSession()}; their orders
 * fill against the simulated best bid and ask.
 *
 * <p>All market state lives on one scheduler thread, so it needs no locks.
 */
public final class SimulatedMarket {

    public static final int DEPTH = 8;
    private static final double VOLATILITY_PER_TICK = 0.0009;
    private static final double TRADE_PROBABILITY = 0.6;
    private static final int HISTORY_TICKS = 720;

    private final Map<String, SimSymbol> symbolsByName = new LinkedHashMap<>();
    private final List<String> symbols;
    private final Random random;
    private final long tickMillis;
    private final ScheduledExecutorService executor;
    private final AtomicLong nextOrderId = new AtomicLong(1);
    private final AtomicLong nextTradeId = new AtomicLong(1);
    private final List<Session> sessions = new CopyOnWriteArrayList<>();
    private final Map<Long, Resting> restingOrders = new LinkedHashMap<>();
    private boolean started;

    public SimulatedMarket(Map<String, Long> startingPricesCents, long seed, long tickMillis) {
        startingPricesCents.forEach((symbol, price) -> symbolsByName.put(symbol, new SimSymbol(symbol, price)));
        this.symbols = List.copyOf(symbolsByName.keySet());
        this.random = new Random(seed);
        this.tickMillis = tickMillis;
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "simulated-market");
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Four listed stocks ticking four times a second. */
    public static SimulatedMarket withDefaultSymbols() {
        Map<String, Long> prices = new LinkedHashMap<>();
        prices.put("AAPL", 23_450L);
        prices.put("MSFT", 41_820L);
        prices.put("NVDA", 18_275L);
        prices.put("TSLA", 34_610L);
        return new SimulatedMarket(prices, System.nanoTime(), 250);
    }

    /** A new, not yet connected trader session. */
    public ExchangeGateway newSession() {
        return new Session();
    }

    public List<String> symbols() {
        return symbols;
    }

    public void shutdown() {
        executor.shutdownNow();
    }

    /** Starts ticking on the first connect, after replaying some history so charts are not empty. */
    private synchronized void startIfNeeded() {
        if (!started) {
            started = true;
            executor.execute(this::backfillHistory);
            executor.scheduleAtFixedRate(() -> tickAll(System.currentTimeMillis()), tickMillis, tickMillis,
                    TimeUnit.MILLISECONDS);
        }
    }

    // ---- everything below runs on the simulated-market thread ----

    private void backfillHistory() {
        long start = System.currentTimeMillis() - HISTORY_TICKS * tickMillis;
        for (int i = 0; i < HISTORY_TICKS; i++) {
            tickAll(start + i * tickMillis);
        }
    }

    private void tickAll(long now) {
        for (SimSymbol sim : symbolsByName.values()) {
            tick(sim, now);
        }
    }

    private void tick(SimSymbol sim, long now) {
        sim.mid = Math.max(100, Math.round(sim.mid * Math.exp(random.nextGaussian() * VOLATILITY_PER_TICK)));
        long halfSpread = Math.max(1, Math.round(sim.mid * 0.0003));
        sim.bestBid = sim.mid - halfSpread;
        sim.bestAsk = sim.mid + halfSpread;

        if (random.nextDouble() < TRADE_PROBABILITY) {
            boolean buyerAggressed = random.nextBoolean();
            long price = buyerAggressed ? sim.bestAsk : sim.bestBid;
            long quantity = (1 + random.nextInt(12)) * 10L;
            String buyer = "sim-flow-" + random.nextInt(5);
            String seller = "sim-flow-" + (5 + random.nextInt(5));
            publishTrade(sim, new Trade(nextTradeId.getAndIncrement(), sim.symbol, 0, 0, buyer, seller, price,
                    quantity, now));
        }

        fillCrossingRestingOrders(sim, now);
        publishBook(sim, now);
        publishQuote(sim, now);
    }

    private void handleMarket(Session session, long orderId, String symbol, Side side, long quantity) {
        SimSymbol sim = symbolsByName.get(symbol);
        String problem = validate(session, sim, quantity);
        if (problem != null) {
            session.ack(new OrderAck(orderId, false, problem));
            return;
        }
        session.ack(new OrderAck(orderId, true, "accepted"));
        long price = side == Side.BUY ? sim.bestAsk : sim.bestBid;
        fill(session, sim, orderId, side, quantity, price, System.currentTimeMillis());
    }

    private void handleLimit(Session session, long orderId, String symbol, Side side, long quantity,
            long limitPriceCents) {
        SimSymbol sim = symbolsByName.get(symbol);
        String problem = validate(session, sim, quantity);
        if (problem == null && limitPriceCents <= 0) {
            problem = "limit price must be positive";
        }
        if (problem != null) {
            session.ack(new OrderAck(orderId, false, problem));
            return;
        }
        LimitOrder order = new LimitOrder(orderId, session.traderId, symbol, side, quantity, limitPriceCents,
                System.currentTimeMillis());
        session.ack(new OrderAck(orderId, true, "accepted"));
        long opposite = side == Side.BUY ? sim.bestAsk : sim.bestBid;
        if (order.canTradeAt(opposite)) {
            fill(session, sim, orderId, side, quantity, opposite, System.currentTimeMillis());
        } else {
            restingOrders.put(orderId, new Resting(order, session));
        }
    }

    private void handleCancel(Session session, long orderId) {
        Resting resting = restingOrders.get(orderId);
        if (resting != null && resting.owner == session) {
            restingOrders.remove(orderId);
            session.ack(new OrderAck(orderId, true, "cancelled"));
        } else {
            session.ack(new OrderAck(orderId, false, "order is not open"));
        }
    }

    private String validate(Session session, SimSymbol sim, long quantity) {
        if (session.traderId == null) {
            return "not connected";
        }
        if (sim == null) {
            return "unknown symbol";
        }
        if (quantity <= 0) {
            return "quantity must be positive";
        }
        return null;
    }

    private void fillCrossingRestingOrders(SimSymbol sim, long now) {
        Iterator<Resting> it = restingOrders.values().iterator();
        while (it.hasNext()) {
            Resting resting = it.next();
            LimitOrder order = resting.order;
            if (!order.getSymbol().equals(sim.symbol)) {
                continue;
            }
            long opposite = order.getSide() == Side.BUY ? sim.bestAsk : sim.bestBid;
            if (order.canTradeAt(opposite)) {
                it.remove();
                fill(resting.owner, sim, order.getOrderId(), order.getSide(), order.getRemainingQuantity(),
                        order.getLimitPriceCents(), now);
            }
        }
    }

    private void fill(Session session, SimSymbol sim, long orderId, Side side, long quantity, long price, long now) {
        boolean buys = side == Side.BUY;
        Trade trade = new Trade(nextTradeId.getAndIncrement(), sim.symbol,
                buys ? orderId : 0, buys ? 0 : orderId,
                buys ? session.traderId : "sim-market-maker", buys ? "sim-market-maker" : session.traderId,
                price, quantity, now);
        publishTrade(sim, trade);
    }

    private void publishTrade(SimSymbol sim, Trade trade) {
        sim.last = trade.priceCents();
        sim.volume += trade.quantity();
        sessions.forEach(s -> s.tradeListeners.forEach(listener -> listener.onTrade(trade)));
    }

    private void publishBook(SimSymbol sim, long now) {
        long step = Math.max(1, Math.round(sim.mid * 0.0002));
        List<BookLevel> bids = new ArrayList<>(DEPTH);
        List<BookLevel> asks = new ArrayList<>(DEPTH);
        for (int i = 0; i < DEPTH; i++) {
            bids.add(new BookLevel(sim.bestBid - i * step, (1 + random.nextInt(25 + i * 6)) * 10L,
                    1 + random.nextInt(4 + i)));
            asks.add(new BookLevel(sim.bestAsk + i * step, (1 + random.nextInt(25 + i * 6)) * 10L,
                    1 + random.nextInt(4 + i)));
        }
        BookSnapshot book = new BookSnapshot(sim.symbol, bids, asks, now);
        sessions.forEach(s -> s.bookListeners.forEach(listener -> listener.onBook(book)));
    }

    private void publishQuote(SimSymbol sim, long now) {
        Quote quote = new Quote(sim.symbol, sim.bestBid, sim.bestAsk, sim.last, sim.volume, now);
        sessions.forEach(s -> s.quoteListeners.forEach(listener -> listener.onQuote(quote)));
    }

    /** One connected trader. Public methods are thread-safe; work is queued onto the market thread. */
    private final class Session implements ExchangeGateway {

        private final List<TradeListener> tradeListeners = new CopyOnWriteArrayList<>();
        private final List<QuoteListener> quoteListeners = new CopyOnWriteArrayList<>();
        private final List<BookListener> bookListeners = new CopyOnWriteArrayList<>();
        private final List<Consumer<OrderAck>> ackListeners = new CopyOnWriteArrayList<>();
        private volatile String traderId;

        @Override
        public String connect(String username, char[] password) {
            if (traderId != null) {
                throw new IllegalStateException("already connected as " + traderId);
            }
            traderId = username;
            sessions.add(this);
            startIfNeeded();
            return username;
        }

        @Override
        public List<String> symbols() {
            return symbols;
        }

        @Override
        public long placeLimitOrder(String symbol, Side side, long quantity, long limitPriceCents) {
            long orderId = nextOrderId.getAndIncrement();
            executor.execute(() -> handleLimit(this, orderId, symbol, side, quantity, limitPriceCents));
            return orderId;
        }

        @Override
        public long placeMarketOrder(String symbol, Side side, long quantity) {
            long orderId = nextOrderId.getAndIncrement();
            executor.execute(() -> handleMarket(this, orderId, symbol, side, quantity));
            return orderId;
        }

        @Override
        public void cancelOrder(String symbol, long orderId) {
            executor.execute(() -> handleCancel(this, orderId));
        }

        @Override
        public void addTradeListener(TradeListener listener) {
            tradeListeners.add(listener);
        }

        @Override
        public void addQuoteListener(QuoteListener listener) {
            quoteListeners.add(listener);
        }

        @Override
        public void addBookListener(BookListener listener) {
            bookListeners.add(listener);
        }

        @Override
        public void addOrderAckListener(Consumer<OrderAck> listener) {
            ackListeners.add(listener);
        }

        @Override
        public String description() {
            return "Simulated market";
        }

        @Override
        public void close() {
            sessions.remove(this);
            if (!executor.isShutdown()) {
                executor.execute(() -> restingOrders.values().removeIf(r -> r.owner == this));
            }
        }

        void ack(OrderAck ack) {
            ackListeners.forEach(listener -> listener.accept(ack));
        }
    }

    private record Resting(LimitOrder order, Session owner) {
    }

    /** Mutable per-symbol state; only touched on the market thread. */
    private static final class SimSymbol {
        final String symbol;
        long mid;
        long bestBid;
        long bestAsk;
        long last;
        long volume;

        SimSymbol(String symbol, long startPriceCents) {
            this.symbol = symbol;
            this.mid = startPriceCents;
            this.bestBid = startPriceCents - 1;
            this.bestAsk = startPriceCents + 1;
            this.last = startPriceCents;
        }
    }
}
