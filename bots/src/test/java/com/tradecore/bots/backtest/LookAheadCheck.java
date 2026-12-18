package com.tradecore.bots.backtest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.tradecore.bots.TradingStrategy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

/** Test helper shared by the strategy tests: proves a strategy never uses prices from the future. */
public final class LookAheadCheck {

    private LookAheadCheck() {
    }

    /**
     * Look-ahead check: change every price after day {@code k}. A strategy that
     * only uses the past must send exactly the same orders up to day k, so every
     * fill up to and including day k must be identical.
     */
    public static void assertNoLookAhead(Supplier<TradingStrategy> strategy, List<HistoricalBar> bars,
            int k) {
        List<HistoricalBar> altered = new ArrayList<>(bars.subList(0, k + 1));
        Random random = new Random(99);
        for (HistoricalBar b : bars.subList(k + 1, bars.size())) {
            long shift = random.nextInt(4_001) - 2_000; // a completely different future
            altered.add(new HistoricalBar(b.date(), Math.max(1, b.open() + shift), Math.max(1, b.high() + shift),
                    Math.max(1, b.low() + shift), Math.max(1, b.close() + shift), b.volume()));
        }
        LocalDate cutoff = bars.get(k).date();
        List<BacktestReport.FillRecord> original = new Backtester(1_000_000_00).run(strategy.get(), bars).fills()
                .stream().filter(f -> !f.date().isAfter(cutoff)).toList();
        List<BacktestReport.FillRecord> changed = new Backtester(1_000_000_00).run(strategy.get(), altered).fills()
                .stream().filter(f -> !f.date().isAfter(cutoff)).toList();
        assertEquals(original, changed, "the strategy's trades up to " + cutoff + " depended on later prices");
    }
}
