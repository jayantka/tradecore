package com.tradecore.bots.backtest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;
import com.tradecore.bots.strategy.BuyAndHold;
import com.tradecore.bots.strategy.MovingAverageCrossover;
import com.tradecore.bots.strategy.NeverTrade;
import com.tradecore.bots.strategy.NoiseTrader;
import com.tradecore.common.model.Side;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Trading costs, risk metrics, the chronological split, and a look-ahead check for the strategies. */
class EvaluationTest {

    private static HistoricalBar bar(int day, long price) {
        return new HistoricalBar(LocalDate.of(2024, 1, 1).plusDays(day), price, price, price, price, 1_000);
    }

    /** A random walk of {@code n} daily bars. */
    private static List<HistoricalBar> walk(int n, long seed) {
        Random random = new Random(seed);
        List<HistoricalBar> bars = new ArrayList<>();
        long price = 100_00;
        for (int i = 0; i < n; i++) {
            long open = price;
            price = Math.max(1_00, price + random.nextInt(201) - 100);
            bars.add(new HistoricalBar(LocalDate.of(2020, 1, 1).plusDays(i), open, Math.max(open, price) + 20,
                    Math.min(open, price) - 20, price, 1_000));
        }
        return bars;
    }

    /** Buys 10 on the first bar and sells them on the third. */
    private static TradingStrategy roundTrip() {
        return new TradingStrategy() {
            private int seen;

            @Override
            public String name() {
                return "round trip";
            }

            @Override
            public String symbol() {
                return "X";
            }

            @Override
            public void onTick(MarketTick tick, OrderSink orders) {
                if (seen == 0) {
                    orders.buyMarket("X", 10);
                } else if (seen == 2) {
                    orders.sellMarket("X", 10);
                }
                seen++;
            }
        };
    }

    @Test
    void costsArePaidOnBothSidesAndShowUpInEquity() {
        List<HistoricalBar> flat = List.of(bar(0, 100_00), bar(1, 100_00), bar(2, 100_00), bar(3, 100_00),
                bar(4, 100_00));
        BacktestReport free = new Backtester(10_000_00).run(roundTrip(), flat);
        BacktestReport costly = new Backtester(10_000_00, new TradingCosts(10, 100)).run(roundTrip(), flat);

        assertEquals(10_000_00, free.finalEquityCents(), "a flat market with no costs breaks even");
        // Each side: 10 bp of $100 = 10 cents a share, plus $1 spread over 10 shares = 10 cents a share.
        assertEquals(2 * 10 * 20, costly.totalCostsCents());
        assertEquals(10_000_00 - 400, costly.finalEquityCents());
        assertEquals(1, costly.closingTrades());
        assertEquals(0, costly.winningTrades(), "costs turned a break-even trade into a loss");
        assertEquals(1, costly.maxConsecutiveLosses());
    }

    @Test
    void effectivePriceNeverGoesBelowOneCent() {
        assertEquals(1, new TradingCosts(0, 10_000).effectivePriceCents(Side.SELL, 50, 1));
        // 5 bp of $100.50 is 5 cents; a 1-cent commission over 3 shares rounds up to 1 cent each.
        assertEquals(10_050 + 5 + 1, new TradingCosts(5, 1).effectivePriceCents(Side.BUY, 10_050, 3));
    }

    @Test
    void sharpeIsZeroForFlatEquityAndPositiveForSteadyGains() {
        List<HistoricalBar> flat = List.of(bar(0, 100_00), bar(1, 100_00), bar(2, 100_00), bar(3, 100_00));
        assertEquals(0.0, new Backtester(10_000_00).run(new NeverTrade("X"), flat).sharpeRatio(), 1e-9);

        List<HistoricalBar> rising = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            rising.add(bar(i, 100_00 + i * 50 + (i % 2) * 10)); // up every day, a little unevenly
        }
        BacktestReport held = new Backtester(10_000_00).run(new BuyAndHold("X", 50), rising);
        assertTrue(held.sharpeRatio() > 3, "steady gains have a high Sharpe: " + held.sharpeRatio());
    }

    @Test
    void windowRebasesOnTheEquityAtThePreviousClose() {
        List<HistoricalBar> bars = List.of(bar(0, 100_00), bar(1, 100_00), bar(2, 110_00), bar(3, 121_00));
        BacktestReport full = new Backtester(10_000_00).run(new BuyAndHold("X", 10), bars);
        BacktestReport lastTwo = full.window(bars.get(2).date(), bars.get(3).date());

        assertEquals(10_000_00, lastTwo.startingCashCents(), "equity at the close before the window");
        assertEquals(10_000_00 + 10 * 21_00, lastTwo.finalEquityCents());
        assertEquals(2, lastTwo.equityCurve().size());
        assertEquals(21.0, lastTwo.buyAndHoldReturnPercent(), 1e-9, "price $100 to $121 within the window");
        assertEquals(0, lastTwo.fills().size(), "the buy happened before the window");
    }

    @Test
    void splitIsChronologicalSixtyTwentyTwenty() {
        List<HistoricalBar> bars = walk(100, 1);
        StrategyEvaluation.Split split = StrategyEvaluation.split(bars);
        assertEquals(bars.get(0).date(), split.start());
        assertEquals(bars.get(60).date(), split.validationStart());
        assertEquals(bars.get(80).date(), split.testStart());
        assertEquals(bars.get(99).date(), split.end());

        List<StrategyEvaluation.Row> rows = StrategyEvaluation.evaluate(List.of(
                new StrategyEvaluation.Candidate("cash", () -> new NeverTrade("X"))), bars, 10_000_00,
                TradingCosts.typical());
        assertEquals(2, rows.size());
        assertEquals(0.0, rows.get(1).report().totalReturnPercent(), 1e-9);
        assertTrue(StrategyEvaluation.table(rows, split, TradingCosts.typical()).contains("test"));
    }

    @Test
    void ruleBasedStrategiesDoNotLookAhead() {
        List<HistoricalBar> bars = walk(400, 7);
        LookAheadCheck.assertNoLookAhead(() -> new MovingAverageCrossover("X", 5, 20, 10), bars, 250);
        LookAheadCheck.assertNoLookAhead(() -> new NoiseTrader("X", 0.3, 10, 50, 3), bars, 250);
        LookAheadCheck.assertNoLookAhead(() -> new BuyAndHold("X", 10), bars, 250);
    }
}
