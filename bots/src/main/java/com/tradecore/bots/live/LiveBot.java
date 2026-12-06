package com.tradecore.bots.live;

import com.tradecore.bots.Fill;
import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;
import com.tradecore.common.accounting.Portfolio;
import com.tradecore.common.gateway.ExchangeGateway;
import com.tradecore.common.model.Quote;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.common.protocol.OrderAck;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs one strategy against a live exchange connection. Gateway events are
 * queued onto the bot's own thread (producer-consumer), so a slow strategy
 * never stalls the market feed and the strategy never runs on two threads.
 */
public final class LiveBot implements OrderSink {

    private static final Logger LOG = LoggerFactory.getLogger(LiveBot.class);
    /** Quotes older than this (replayed history, a backed-up queue) are not traded on. */
    private static final long MAX_QUOTE_AGE_MILLIS = 2_000;

    private final String botId;
    private final TradingStrategy strategy;
    private final ExchangeGateway gateway;
    private final Portfolio portfolio;
    private final ExecutorService worker;
    private long trades;
    private long rejects;
    private volatile BotStats stats;

    public LiveBot(String botId, TradingStrategy strategy, ExchangeGateway gateway, long startingCashCents) {
        this.botId = botId;
        this.strategy = strategy;
        this.gateway = gateway;
        this.portfolio = new Portfolio(startingCashCents);
        this.worker = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "bot-" + botId);
            thread.setDaemon(true);
            return thread;
        });
        publishStats();
    }

    /** Subscribes to the feed and logs in. */
    public void start() throws IOException {
        gateway.addQuoteListener(quote -> {
            if (quote.symbol().equals(strategy.symbol())) {
                worker.execute(() -> onQuote(quote));
            }
        });
        gateway.addTradeListener(trade -> {
            if (botId.equals(trade.buyerId()) || botId.equals(trade.sellerId())) {
                worker.execute(() -> onOwnTrade(trade));
            }
        });
        gateway.addOrderAckListener(ack -> worker.execute(() -> onAck(ack)));
        gateway.connect(botId, new char[0]);
        LOG.info("Bot {} started: {} on {}", botId, strategy.name(), strategy.symbol());
    }

    public void stop() {
        worker.shutdownNow();
        gateway.close();
    }

    public BotStats stats() {
        return stats;
    }

    // ---- bot thread ----

    private void onQuote(Quote quote) {
        if (quote.lastPriceCents() <= 0) {
            return;
        }
        portfolio.mark(quote.symbol(), quote.lastPriceCents());
        if (System.currentTimeMillis() - quote.timestampMillis() > MAX_QUOTE_AGE_MILLIS) {
            publishStats();
            return;
        }
        MarketTick tick = new MarketTick(quote.symbol(), quote.timestampMillis(), quote.lastPriceCents(),
                quote.bestBidCents(), quote.bestAskCents());
        try {
            strategy.onTick(tick, this);
        } catch (RuntimeException e) {
            LOG.warn("Bot {} strategy failed on tick", botId, e);
        }
        publishStats();
    }

    private void onOwnTrade(Trade trade) {
        Side side = botId.equals(trade.buyerId()) ? Side.BUY : Side.SELL;
        long orderId = side == Side.BUY ? trade.buyOrderId() : trade.sellOrderId();
        portfolio.applyFill(trade.symbol(), side, trade.quantity(), trade.priceCents());
        trades++;
        try {
            strategy.onFill(new Fill(trade.symbol(), side, trade.quantity(), trade.priceCents(), orderId,
                    trade.timestampMillis()), this);
        } catch (RuntimeException e) {
            LOG.warn("Bot {} strategy failed on fill", botId, e);
        }
        publishStats();
    }

    private void onAck(OrderAck ack) {
        if (!ack.accepted() && !"order is not open".equals(ack.reason())) {
            rejects++;
            LOG.debug("Bot {} order {} rejected: {}", botId, ack.orderId(), ack.reason());
        }
    }

    private void publishStats() {
        stats = new BotStats(botId, strategy.name(), strategy.symbol(), portfolio.quantity(strategy.symbol()),
                trades, portfolio.equityCents(), portfolio.totalPnlCents(), rejects);
    }

    // ---- OrderSink: called by the strategy on the bot thread ----

    @Override
    public long buyMarket(String symbol, long quantity) {
        return gateway.placeMarketOrder(symbol, Side.BUY, quantity);
    }

    @Override
    public long sellMarket(String symbol, long quantity) {
        return gateway.placeMarketOrder(symbol, Side.SELL, quantity);
    }

    @Override
    public long buyLimit(String symbol, long quantity, long limitPriceCents) {
        return gateway.placeLimitOrder(symbol, Side.BUY, quantity, limitPriceCents);
    }

    @Override
    public long sellLimit(String symbol, long quantity, long limitPriceCents) {
        return gateway.placeLimitOrder(symbol, Side.SELL, quantity, limitPriceCents);
    }

    @Override
    public void cancel(String symbol, long orderId) {
        gateway.cancelOrder(symbol, orderId);
    }

    @Override
    public long position(String symbol) {
        return portfolio.quantity(symbol);
    }

    @Override
    public long cashCents() {
        return portfolio.cashCents();
    }
}
