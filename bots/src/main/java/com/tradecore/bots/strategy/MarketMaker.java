package com.tradecore.bots.strategy;

import com.tradecore.bots.Fill;
import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;

/**
 * Liquidity provider: every few ticks it cancels its quotes and re-quotes a bid
 * and an ask 0.05% either side of the last trade price, earning the spread when
 * both sides trade. Stops quoting the side that would push its inventory past
 * the limit.
 *
 * <p>A quote that is only partly filled stays in the book, so it is tracked
 * until all of it has traded and cancelled with the other quote otherwise.
 */
public final class MarketMaker implements TradingStrategy {

    private final String symbol;
    private final long quoteSize;
    private final long maxInventory;
    private final int requoteEveryTicks;
    private long bidId;
    private long askId;
    private long bidRemaining;
    private long askRemaining;
    private int ticksSinceQuote;

    public MarketMaker(String symbol, long quoteSize, long maxInventory, int requoteEveryTicks) {
        this.symbol = symbol;
        this.quoteSize = quoteSize;
        this.maxInventory = maxInventory;
        this.requoteEveryTicks = requoteEveryTicks;
        this.ticksSinceQuote = requoteEveryTicks;
    }

    @Override
    public String name() {
        return "Market maker";
    }

    @Override
    public String symbol() {
        return symbol;
    }

    @Override
    public void onTick(MarketTick tick, OrderSink orders) {
        if (++ticksSinceQuote < requoteEveryTicks) {
            return;
        }
        // Re-centre on the last trade price every time. Copying the current best bid and ask
        // (our own quotes) would pin the price forever; re-centring lets each trade move it,
        // so buyers push the price up and sellers push it down.
        long halfSpread = Math.max(1, tick.lastCents() * 5 / 10_000);
        long bid = tick.lastCents() - halfSpread;
        long ask = tick.lastCents() + halfSpread;
        if (bid <= 0 || ask <= bid) {
            return;
        }
        ticksSinceQuote = 0;
        cancelQuotes(orders);
        long position = orders.position(symbol);
        if (position + quoteSize <= maxInventory) {
            bidId = orders.buyLimit(symbol, quoteSize, bid);
            bidRemaining = quoteSize;
        }
        if (position - quoteSize >= -maxInventory) {
            askId = orders.sellLimit(symbol, quoteSize, ask);
            askRemaining = quoteSize;
        }
    }

    @Override
    public void onFill(Fill fill, OrderSink orders) {
        // Forget a quote only once all of it has traded; a partly filled quote is still
        // in the book and must be cancelled at the next re-quote.
        if (bidId != 0 && fill.orderId() == bidId) {
            bidRemaining -= fill.quantity();
            if (bidRemaining <= 0) {
                bidId = 0;
            }
        } else if (askId != 0 && fill.orderId() == askId) {
            askRemaining -= fill.quantity();
            if (askRemaining <= 0) {
                askId = 0;
            }
        }
    }

    private void cancelQuotes(OrderSink orders) {
        if (bidId != 0) {
            orders.cancel(symbol, bidId);
            bidId = 0;
        }
        if (askId != 0) {
            orders.cancel(symbol, askId);
            askId = 0;
        }
    }
}
