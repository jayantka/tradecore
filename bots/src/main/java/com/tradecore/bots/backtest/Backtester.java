package com.tradecore.bots.backtest;

import com.tradecore.bots.Fill;
import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;
import com.tradecore.bots.backtest.BacktestReport.EquityPoint;
import com.tradecore.bots.backtest.BacktestReport.FillRecord;
import com.tradecore.common.accounting.Portfolio;
import com.tradecore.common.model.Side;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Replays daily bars through a strategy. The strategy sees each bar's close;
 * orders it sends then fill on the next bar, so it can never trade on a price
 * it has not seen yet. Market orders fill at the next open; limit orders fill
 * when the next bar's range reaches the limit (at the open if it gaps through).
 * Optional {@link TradingCosts} make every fill a little worse.
 */
public final class Backtester {

    private final long startingCashCents;
    private final TradingCosts costs;

    /** A backtest with no trading costs. */
    public Backtester(long startingCashCents) {
        this(startingCashCents, TradingCosts.NONE);
    }

    public Backtester(long startingCashCents, TradingCosts costs) {
        this.startingCashCents = startingCashCents;
        this.costs = costs;
    }

    public BacktestReport run(TradingStrategy strategy, List<HistoricalBar> bars) {
        if (bars.size() < 2) {
            throw new IllegalArgumentException("need at least two bars");
        }
        String symbol = strategy.symbol();
        Portfolio portfolio = new Portfolio(startingCashCents);
        Sink sink = new Sink(symbol, portfolio);
        List<EquityPoint> curve = new ArrayList<>();
        List<FillRecord> fills = new ArrayList<>();
        int closing = 0;
        int winning = 0;
        long peak = startingCashCents;
        double maxDrawdown = 0;

        for (HistoricalBar bar : bars) {
            long time = bar.date().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli();

            // 1. Orders sent on the previous bar fill against this bar.
            for (Fill quoted : sink.fillAgainst(bar, time)) {
                // Costs are paid through the price, so realized P&L and equity already include them.
                long paid = costs.effectivePriceCents(quoted.side(), quoted.priceCents(), quoted.quantity());
                Fill fill = new Fill(symbol, quoted.side(), quoted.quantity(), paid, quoted.orderId(),
                        quoted.timestampMillis());
                long costCents = Math.abs(paid - quoted.priceCents()) * quoted.quantity();
                long realized = portfolio.applyFill(symbol, fill.side(), fill.quantity(), fill.priceCents());
                fills.add(new FillRecord(bar.date(), fill.side(), fill.quantity(), fill.priceCents(), realized,
                        costCents));
                if (realized != 0) {
                    closing++;
                    if (realized > 0) {
                        winning++;
                    }
                }
                strategy.onFill(fill, sink);
            }

            // 2. Value the account at the close and track drawdown from the peak.
            portfolio.mark(symbol, bar.close());
            long equity = portfolio.equityCents();
            peak = Math.max(peak, equity);
            double drawdown = peak == 0 ? 0 : (peak - equity) * 100.0 / peak;
            maxDrawdown = Math.max(maxDrawdown, drawdown);
            curve.add(new EquityPoint(bar.date(), bar.close(), equity, drawdown));

            // 3. The strategy sees the close and may send orders for the next bar.
            strategy.onTick(new MarketTick(symbol, time, bar.close(), bar.close(), bar.close()), sink);
        }

        HistoricalBar first = bars.get(0);
        HistoricalBar last = bars.get(bars.size() - 1);
        long finalEquity = curve.get(curve.size() - 1).equityCents();
        return new BacktestReport(strategy.name(), symbol, first.date(), last.date(), startingCashCents, finalEquity,
                percent(finalEquity - startingCashCents, startingCashCents),
                percent(last.close() - first.close(), first.close()),
                maxDrawdown, closing, winning, curve, fills);
    }

    private static double percent(long change, long base) {
        return base == 0 ? 0 : change * 100.0 / base;
    }

    /** Collects the strategy's orders and fills them against the following bar. */
    private static final class Sink implements OrderSink {

        private record Pending(long id, Side side, long quantity, long limitCents) {
        }

        private final String symbol;
        private final Portfolio portfolio;
        private final Map<Long, Pending> working = new LinkedHashMap<>();
        private long nextId = 1;

        Sink(String symbol, Portfolio portfolio) {
            this.symbol = symbol;
            this.portfolio = portfolio;
        }

        List<Fill> fillAgainst(HistoricalBar bar, long time) {
            List<Fill> result = new ArrayList<>();
            Iterator<Pending> it = working.values().iterator();
            while (it.hasNext()) {
                Pending order = it.next();
                long price;
                if (order.limitCents() == 0) {
                    price = bar.open();
                } else if (order.side() == Side.BUY && bar.low() <= order.limitCents()) {
                    price = Math.min(bar.open(), order.limitCents());
                } else if (order.side() == Side.SELL && bar.high() >= order.limitCents()) {
                    price = Math.max(bar.open(), order.limitCents());
                } else {
                    continue;
                }
                it.remove();
                result.add(new Fill(symbol, order.side(), order.quantity(), price, order.id(), time));
            }
            return result;
        }

        private long add(String orderSymbol, Side side, long quantity, long limitCents) {
            if (!symbol.equals(orderSymbol) || quantity <= 0) {
                return 0;
            }
            long id = nextId++;
            working.put(id, new Pending(id, side, quantity, limitCents));
            return id;
        }

        @Override
        public long buyMarket(String s, long quantity) {
            return add(s, Side.BUY, quantity, 0);
        }

        @Override
        public long sellMarket(String s, long quantity) {
            return add(s, Side.SELL, quantity, 0);
        }

        @Override
        public long buyLimit(String s, long quantity, long limitPriceCents) {
            return add(s, Side.BUY, quantity, limitPriceCents);
        }

        @Override
        public long sellLimit(String s, long quantity, long limitPriceCents) {
            return add(s, Side.SELL, quantity, limitPriceCents);
        }

        @Override
        public void cancel(String s, long orderId) {
            working.remove(orderId);
        }

        @Override
        public long position(String s) {
            return portfolio.quantity(s);
        }

        @Override
        public long cashCents() {
            return portfolio.cashCents();
        }
    }
}
