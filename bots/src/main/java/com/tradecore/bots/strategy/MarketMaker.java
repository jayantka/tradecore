package com.tradecore.bots.strategy;

import com.tradecore.bots.Fill;
import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;

/**
 * Liquidity provider: keeps a bid at the best bid and an ask at the best ask,
 * earning the spread when both sides trade. Stops quoting the side that would
 * push its inventory past the limit.
 */
public final class MarketMaker implements TradingStrategy {

    private final String symbol;
    private final long quoteSize;
    private final long maxInventory;
    private final int requoteEveryTicks;
    private long bidId;
    private long askId;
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
        if (++ticksSinceQuote < requoteEveryTicks || tick.bidCents() <= 0 || tick.askCents() <= tick.bidCents()) {
            return;
        }
        ticksSinceQuote = 0;
        cancelQuotes(orders);
        long position = orders.position(symbol);
        if (position + quoteSize <= maxInventory) {
            bidId = orders.buyLimit(symbol, quoteSize, tick.bidCents());
        }
        if (position - quoteSize >= -maxInventory) {
            askId = orders.sellLimit(symbol, quoteSize, tick.askCents());
        }
    }

    @Override
    public void onFill(Fill fill, OrderSink orders) {
        if (fill.orderId() == bidId) {
            bidId = 0;
        } else if (fill.orderId() == askId) {
            askId = 0;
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
