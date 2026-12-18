package com.tradecore.bots.ml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.bots.MarketTick;
import com.tradecore.bots.RecordingSink;
import com.tradecore.bots.backtest.BacktestReport;
import com.tradecore.bots.backtest.Backtester;
import com.tradecore.bots.backtest.CsvBars;
import com.tradecore.bots.backtest.HistoricalBar;
import com.tradecore.bots.backtest.LookAheadCheck;
import com.tradecore.bots.backtest.SampleData;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class RegressionBotTest {

    private static MarketTick tick(long price) {
        return new MarketTick("X", 0, price, price - 1, price + 1);
    }

    // ---- statistics and features ----

    @Test
    void descriptiveStatistics() {
        double[] values = {2, 4, 4, 4, 5, 5, 7, 9};
        assertEquals(5.0, PriceStatistics.mean(values), 1e-12);
        assertEquals(32.0 / 7, PriceStatistics.variance(values), 1e-12); // sample variance, n - 1
        assertEquals(Math.sqrt(32.0 / 7), PriceStatistics.standardDeviation(values), 1e-12);
        assertEquals(0.0, PriceStatistics.variance(new double[] {3}), 0);
        assertThrows(IllegalArgumentException.class, () -> PriceStatistics.mean(new double[0]));
    }

    @Test
    void returnsBetweenConsecutivePrices() {
        double[] returns = PriceStatistics.returns(List.of(100L, 110L, 99L));
        assertEquals(2, returns.length);
        assertEquals(0.10, returns[0], 1e-12);
        assertEquals(-0.10, returns[1], 1e-12);
    }

    @Test
    void featuresUseOnlyPastPrices() {
        PriceFeatures features = new PriceFeatures(3);
        List<Long> prices = List.of(100L, 100L, 110L, 121L, 999_999L);

        double[] x = features.at(prices, 3);

        assertEquals(0.10, x[0], 1e-12); // 110 -> 121
        assertEquals(0.10, x[1], 1e-12); // 100 -> 110
        assertEquals(0.00, x[2], 1e-12); // 100 -> 100
        assertEquals(121 / ((100 + 110 + 121) / 3.0) - 1, x[3], 1e-12);
        assertEquals(PriceStatistics.standardDeviation(new double[] {0, 0.1, 0.1}), x[4], 1e-12);
        assertEquals(999_999.0 / 121 - 1, PriceFeatures.nextReturn(prices, 3), 1e-12);
        assertThrows(IllegalArgumentException.class, () -> features.at(prices, 2));
    }

    // ---- the bot ----

    @Test
    void waitsForEnoughDataBeforeTrading() {
        RegressionBot bot = new RegressionBot("X", 100);
        RecordingSink sink = new RecordingSink(true);
        for (long p = 10_000; p < 10_025; p++) {
            bot.onTick(tick(p), sink);
        }
        assertFalse(bot.isTrained());
        assertTrue(sink.orders.isEmpty());
    }

    @Test
    void aFlatMarketTrainsButNeverTrades() {
        RegressionBot bot = new RegressionBot("X", 100);
        RecordingSink sink = new RecordingSink(true);
        for (int i = 0; i < 500; i++) {
            bot.onTick(tick(10_000), sink);
        }
        assertTrue(bot.isTrained());
        assertEquals(0.0, bot.lastPrediction(), 1e-12);
        assertTrue(sink.orders.isEmpty(), "nothing to predict, so no trades");
    }

    @Test
    void usesTheMidPriceWhenTheBookHasBothSides() {
        assertEquals(10_050, RegressionBot.samplePrice(new MarketTick("X", 0, 9_000, 10_000, 10_100)));
        assertEquals(9_000, RegressionBot.samplePrice(new MarketTick("X", 0, 9_000, 0, 10_100)), "no bid");
        assertEquals(9_000, RegressionBot.samplePrice(new MarketTick("X", 0, 9_000, 9_000, 9_000)), "backtest bar");
    }

    /**
     * Live, the last trade price can sit still for minutes. The live bot samples
     * the mid price once every four quotes (once a second), so it still learns.
     */
    @Test
    void liveBotLearnsFromTheBookEvenWhenTheLastPriceIsStuck() {
        RegressionBot bot = RegressionBot.forLiveQuotes("X", 100);
        RecordingSink sink = new RecordingSink(true);
        Random random = new Random(5);
        long mid = 10_000;
        for (int quote = 1; quote <= 104; quote++) {
            mid += random.nextInt(11) - 5;
            bot.onTick(new MarketTick("X", 0, 9_999, mid - 2, mid + 2), sink);
            if (quote == 100) {
                assertFalse(bot.isTrained(), "25 samples after 100 quotes: not enough yet");
            }
        }
        assertTrue(bot.isTrained(), "26 samples after 104 quotes (about 26 seconds live)");
    }

    /**
     * Prices whose moves persist (each return is 60% of the last plus noise).
     * The model should learn that and buy after a run of gains, then sell
     * after a run of losses.
     */
    @Test
    void learnsMomentumAndTradesOnIt() {
        RegressionBot bot = new RegressionBot("X", 100, 10, 200, 20, 0.15, 0);
        RecordingSink sink = new RecordingSink(true);
        Random random = new Random(7);
        double price = 10_000;
        double lastReturn = 0;
        for (int i = 0; i < 400; i++) {
            lastReturn = 0.6 * lastReturn + random.nextGaussian() * 0.004;
            price *= 1 + lastReturn;
            bot.onTick(tick(Math.round(price)), sink);
        }
        assertTrue(bot.isTrained());

        for (int i = 0; i < 4; i++) {
            price *= 1.01;
            bot.onTick(tick(Math.round(price)), sink);
        }
        assertTrue(bot.lastPrediction() > 0, "rally should predict a rise, got " + bot.lastPrediction());
        assertEquals(100, sink.position);

        for (int i = 0; i < 4; i++) {
            price *= 0.99;
            bot.onTick(tick(Math.round(price)), sink);
        }
        assertTrue(bot.lastPrediction() < 0, "selloff should predict a fall, got " + bot.lastPrediction());
        assertEquals(0, sink.position);
    }

    @Test
    void neverHoldsMoreThanItsQuantityOrGoesShort() {
        RegressionBot bot = new RegressionBot("X", 50, 10, 100, 10, 0, 0);
        RecordingSink sink = new RecordingSink(true);
        Random random = new Random(3);
        double price = 5_000;
        for (int i = 0; i < 3_000; i++) {
            price *= 1 + random.nextGaussian() * 0.01;
            bot.onTick(tick(Math.max(1, Math.round(price))), sink);
            assertTrue(sink.position >= 0 && sink.position <= 50, "position " + sink.position);
        }
        assertFalse(sink.orders.isEmpty());
    }

    @Test
    void cooldownSpacesOutOrders() {
        RegressionBot bot = new RegressionBot("X", 100, 10, 100, 10, 0, 5);
        RecordingSink sink = new RecordingSink(false); // orders never fill, so the bot keeps wanting to buy
        List<Integer> orderTicks = new ArrayList<>();
        Random random = new Random(11);
        double price = 10_000;
        for (int i = 0; i < 2_000; i++) {
            price *= 1 + random.nextGaussian() * 0.005;
            int before = sink.orders.size();
            bot.onTick(tick(Math.round(price)), sink);
            if (sink.orders.size() > before) {
                orderTicks.add(i);
            }
        }
        for (int i = 1; i < orderTicks.size(); i++) {
            assertTrue(orderTicks.get(i) - orderTicks.get(i - 1) >= 5, "orders too close: " + orderTicks);
        }
    }

    @Test
    void runsThroughTheBacktester() throws Exception {
        Path csv = Files.createTempDirectory("ml-bot").resolve("DEMO-daily.csv");
        SampleData.write(csv, LocalDate.of(2023, 1, 2), 500, 10_000, 2026);

        BacktestReport report = new Backtester(100_000_00).run(new RegressionBot("DEMO", 100), CsvBars.load(csv));

        assertEquals(500, report.equityCurve().size());
        assertTrue(report.fills().size() > 0, "the bot traded");
        assertTrue(report.finalEquityCents() > 0);
        assertEquals("Weka regression", report.strategy());
    }

    @Test
    void regressionBotDoesNotLookAhead() throws Exception {
        Path csv = Path.of("..", "data", "sample", "DEMO-daily.csv");
        if (!Files.exists(csv)) {
            return; // the sample data sits one level above the bots module, where Maven runs the tests
        }
        List<HistoricalBar> bars = CsvBars.load(csv);
        // It retrains on a sliding window, so any future price leaking into training would change early trades.
        LookAheadCheck.assertNoLookAhead(() -> new RegressionBot("DEMO", 100), bars,
                bars.size() * 2 / 3);
    }
}
