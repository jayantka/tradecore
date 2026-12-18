package com.tradecore.server.risk;

import com.tradecore.common.exception.InsufficientFundsException;
import com.tradecore.common.exception.InvalidOrderException;
import com.tradecore.common.exception.MarketClosedException;
import com.tradecore.common.model.LimitOrder;
import com.tradecore.common.model.Order;
import com.tradecore.common.model.Prices;
import com.tradecore.common.model.Side;
import com.tradecore.common.model.Trade;
import com.tradecore.server.account.AccountBook;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pre-trade risk checks, run on every order before the engine sees it. Each
 * failure is a checked exception whose message the trader sees in the
 * rejection: {@link MarketClosedException} when the market is shut,
 * {@link InvalidOrderException} for orders the exchange will never take, and
 * {@link InsufficientFundsException} when the trader cannot pay for it right now.
 */
public final class RiskChecker {

    private final RiskLimits limits;
    private final MarketHours hours;
    private final AccountBook accounts;
    /** Last trade price per listed symbol; starts at the reference price. */
    private final Map<String, Long> lastPriceCents = new ConcurrentHashMap<>();

    public RiskChecker(RiskLimits limits, MarketHours hours, AccountBook accounts,
            Map<String, Long> referencePricesCents) {
        this.limits = limits;
        this.hours = hours;
        this.accounts = accounts;
        this.lastPriceCents.putAll(referencePricesCents);
    }

    /** Checks the market, the order and its limits; holds nothing. */
    public void checkOrder(Order order) throws MarketClosedException, InvalidOrderException {
        hours.checkOpen();
        Long last = lastPriceCents.get(order.getSymbol());
        if (last == null) {
            throw new InvalidOrderException("unknown symbol " + order.getSymbol());
        }
        if (order.getQuantity() > limits.maxOrderQuantity()) {
            throw new InvalidOrderException("quantity " + order.getQuantity() + " is over the "
                    + limits.maxOrderQuantity() + " share limit");
        }
        long price = order instanceof LimitOrder limit ? limit.getLimitPriceCents() : last;
        if (order instanceof LimitOrder) {
            long band = last * limits.priceBandPercent() / 100;
            if (price < last - band || price > last + band) {
                throw new InvalidOrderException("limit $" + Prices.format(price) + " is more than "
                        + limits.priceBandPercent() + "% from the last price $" + Prices.format(last));
            }
        }
        long value;
        try {
            value = Math.multiplyExact(order.getQuantity(), price);
        } catch (ArithmeticException e) {
            throw new InvalidOrderException("order value is too large");
        }
        if (value > limits.maxOrderValueCents()) {
            throw new InvalidOrderException("order value $" + Prices.format(value) + " is over the $"
                    + Prices.format(limits.maxOrderValueCents()) + " limit");
        }
    }

    /**
     * Holds the order's cash or shares. A market buy holds its quantity at the
     * top of the price band, the most a fill near the last price should cost.
     *
     * @return the price cap used for a market buy (the server makes the engine
     *         respect it), or 0 for a sell
     */
    public long reserve(Order order) throws InsufficientFundsException {
        long cap = order.getSide() == Side.BUY ? marketBuyCapCents(order.getSymbol()) : 0;
        accounts.reserve(order, cap);
        return cap;
    }

    /** Keeps the reference price for the band check current. */
    public void onTrade(Trade trade) {
        lastPriceCents.put(trade.symbol(), trade.priceCents());
    }

    public long lastPriceCents(String symbol) {
        return lastPriceCents.getOrDefault(symbol, 0L);
    }

    long marketBuyCapCents(String symbol) {
        long last = lastPriceCents.getOrDefault(symbol, 0L);
        return last + last * limits.priceBandPercent() / 100;
    }
}
