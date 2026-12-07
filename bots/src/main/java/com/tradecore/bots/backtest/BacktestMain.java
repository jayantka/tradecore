package com.tradecore.bots.backtest;

import com.tradecore.bots.TradingStrategy;
import com.tradecore.bots.ml.RegressionBot;
import com.tradecore.bots.strategy.MovingAverageCrossover;
import com.tradecore.bots.strategy.NoiseTrader;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Command-line backtest.
 *
 * <pre>
 * --csv data/sample/DEMO-daily.csv   daily bars (Date,Open,High,Low,Close,Volume)
 * --strategy ma|noise|ml             default ma (ml = Weka regression bot)
 * --fast 20 --slow 50                moving-average windows (ma)
 * --qty 100                          shares per trade
 * --cash 100000                      starting cash in dollars
 * --out target/backtest              where the CSV reports go
 * </pre>
 */
public final class BacktestMain {

    private BacktestMain() {
    }

    public static void main(String[] args) throws Exception {
        Path csv = Path.of(option(args, "--csv", "data/sample/DEMO-daily.csv")).toAbsolutePath();
        String kind = option(args, "--strategy", "ma").toLowerCase(Locale.ROOT);
        long qty = Long.parseLong(option(args, "--qty", "100"));
        long cash = Long.parseLong(option(args, "--cash", "100000")) * 100;
        Path out = Path.of(option(args, "--out", "target/backtest")).toAbsolutePath();
        String symbol = option(args, "--symbol", csv.getFileName().toString().split("[-.]")[0].toUpperCase(Locale.ROOT));

        TradingStrategy strategy = switch (kind) {
            case "ma" -> new MovingAverageCrossover(symbol, Integer.parseInt(option(args, "--fast", "20")),
                    Integer.parseInt(option(args, "--slow", "50")), qty);
            case "noise" -> new NoiseTrader(symbol, 0.2, qty, qty * 5, 7);
            case "ml" -> new RegressionBot(symbol, qty);
            default -> throw new IllegalArgumentException("unknown strategy '" + kind
                    + "' (use ma, noise or ml; the market maker needs live quotes, not daily bars)");
        };

        List<HistoricalBar> bars = CsvBars.load(csv);
        BacktestReport report = new Backtester(cash).run(strategy, bars);
        System.out.println(report.summary());
        String prefix = symbol.toLowerCase(Locale.ROOT) + "-" + kind;
        for (Path written : report.writeCsv(out, prefix)) {
            System.out.println("Wrote " + written);
        }
    }

    private static String option(String[] args, String name, String fallback) {
        for (int i = 0; i + 1 < args.length; i++) {
            if (args[i].equals(name)) {
                return args[i + 1];
            }
        }
        return fallback;
    }
}
