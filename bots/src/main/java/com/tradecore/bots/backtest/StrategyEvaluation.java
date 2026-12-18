package com.tradecore.bots.backtest;

import com.tradecore.bots.TradingStrategy;
import com.tradecore.common.model.Prices;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;

/**
 * Compares strategies the way a model should be judged: on data it was not
 * tuned on, after costs, against simple baselines.
 *
 * <p>The bars are split <b>in time order</b>, never shuffled: the first 60% is
 * the training period (the bots learn and warm up there, and any parameter
 * tuning should look only at it), the next 20% is validation, and the last 20%
 * is the out-of-sample test. Each strategy runs once over the whole history,
 * so it can only ever use the past, and is then scored separately on the
 * validation and test windows (see {@link BacktestReport#window}).
 */
public final class StrategyEvaluation {

    /** A strategy to evaluate; a fresh instance is made for the run, so no state leaks between strategies. */
    public record Candidate(String label, Supplier<TradingStrategy> factory) {
    }

    /** Scores for one strategy in one period. */
    public record Row(String period, String strategy, BacktestReport report) {
    }

    /** The three chronological periods: [start, validationStart), [validationStart, testStart), [testStart, end]. */
    public record Split(LocalDate start, LocalDate validationStart, LocalDate testStart, LocalDate end) {
    }

    private StrategyEvaluation() {
    }

    public static Split split(List<HistoricalBar> bars) {
        if (bars.size() < 10) {
            throw new IllegalArgumentException("need at least 10 bars to split into train, validation and test");
        }
        int validation = (int) Math.round(bars.size() * 0.6);
        int test = (int) Math.round(bars.size() * 0.8);
        return new Split(bars.get(0).date(), bars.get(validation).date(), bars.get(test).date(),
                bars.get(bars.size() - 1).date());
    }

    public static List<Row> evaluate(List<Candidate> candidates, List<HistoricalBar> bars, long startingCashCents,
            TradingCosts costs) {
        Split split = split(bars);
        List<Row> rows = new ArrayList<>();
        for (Candidate candidate : candidates) {
            BacktestReport full = new Backtester(startingCashCents, costs).run(candidate.factory().get(), bars);
            rows.add(new Row("validation", candidate.label(),
                    full.window(split.validationStart(), split.testStart().minusDays(1))));
            rows.add(new Row("test", candidate.label(), full.window(split.testStart(), split.end())));
        }
        return rows;
    }

    /** A plain-text table, validation rows then test rows. */
    public static String table(List<Row> rows, Split split, TradingCosts costs) {
        StringBuilder out = new StringBuilder();
        out.append(String.format(Locale.US,
                "Train %s to %s | validation %s to %s | test %s to %s%n"
                        + "Costs: %.1f bp per side, $%.2f per fill%n%n",
                split.start(), split.validationStart().minusDays(1), split.validationStart(),
                split.testStart().minusDays(1), split.testStart(), split.end(),
                costs.basisPointsPerSide(), costs.commissionCentsPerFill() / 100.0));
        String header = String.format(Locale.US, "%-11s %-22s %9s %7s %8s %6s %9s %10s%n",
                "Period", "Strategy", "Return", "Sharpe", "Max DD", "Fills", "Prof. f.", "Costs");
        out.append(header).append("-".repeat(header.length() - 1)).append('\n');
        for (String period : List.of("validation", "test")) {
            for (Row row : rows) {
                if (!row.period().equals(period)) {
                    continue;
                }
                BacktestReport r = row.report();
                out.append(String.format(Locale.US, "%-11s %-22s %+8.2f%% %7.2f %7.2f%% %6d %9s %10s%n",
                        period, row.strategy(), r.totalReturnPercent(), r.sharpeRatio(), r.maxDrawdownPercent(),
                        r.fills().size(), r.profitFactorText(),
                        "$" + Prices.format(r.totalCostsCents())));
            }
        }
        return out.toString();
    }
}
