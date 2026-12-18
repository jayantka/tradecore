package com.tradecore.bots.backtest;

import com.tradecore.common.model.Prices;
import com.tradecore.common.model.Side;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Results of one backtest: summary figures plus the equity curve and every fill. */
public record BacktestReport(
        String strategy,
        String symbol,
        LocalDate from,
        LocalDate to,
        long startingCashCents,
        long finalEquityCents,
        double totalReturnPercent,
        double buyAndHoldReturnPercent,
        double maxDrawdownPercent,
        int closingTrades,
        int winningTrades,
        List<EquityPoint> equityCurve,
        List<FillRecord> fills) {

    /** Equity at one bar's close, and how far below its running peak it is. */
    public record EquityPoint(LocalDate date, long closeCents, long equityCents, double drawdownPercent) {
    }

    /**
     * One simulated fill; realized P&amp;L is non-zero only when it closed part of a position.
     * {@code priceCents} includes trading costs; {@code costCents} is what those costs came to.
     */
    public record FillRecord(LocalDate date, Side side, long quantity, long priceCents, long realizedPnlCents,
            long costCents) {
    }

    /** Trading days in a year, to annualize the Sharpe ratio of daily returns. */
    static final int TRADING_DAYS = 252;

    /** Share of position-reducing fills that made money, in percent; 0 when there were none. */
    public double winRatePercent() {
        return closingTrades == 0 ? 0 : winningTrades * 100.0 / closingTrades;
    }

    /**
     * Annualized Sharpe ratio of the daily equity returns, with a zero
     * risk-free rate: average daily return over its standard deviation, times
     * the square root of 252. 0 when equity never moved.
     */
    public double sharpeRatio() {
        int n = equityCurve.size();
        if (n < 2) {
            return 0;
        }
        // The first return is from the starting equity to the first close.
        double[] returns = new double[n];
        double before = startingCashCents;
        for (int i = 0; i < n; i++) {
            double equity = equityCurve.get(i).equityCents();
            returns[i] = before == 0 ? 0 : (equity - before) / before;
            before = equity;
        }
        double mean = Arrays.stream(returns).average().orElse(0);
        double variance = Arrays.stream(returns).map(r -> (r - mean) * (r - mean)).sum() / (n - 1);
        double sd = Math.sqrt(variance);
        return sd < 1e-12 ? 0 : mean / sd * Math.sqrt(TRADING_DAYS);
    }

    /**
     * Gross realized profit over gross realized loss. Above 1 means the winners
     * paid for the losers. Infinite with profits and no losses, 0 with no profits.
     */
    public double profitFactor() {
        long profit = fills.stream().mapToLong(FillRecord::realizedPnlCents).filter(p -> p > 0).sum();
        long loss = -fills.stream().mapToLong(FillRecord::realizedPnlCents).filter(p -> p < 0).sum();
        if (loss == 0) {
            return profit > 0 ? Double.POSITIVE_INFINITY : 0;
        }
        return (double) profit / loss;
    }

    /** Average realized P&amp;L of the fills that closed shares, in cents; 0 when none did. */
    public long averageClosingPnlCents() {
        return closingTrades == 0 ? 0
                : Math.round(fills.stream().mapToLong(FillRecord::realizedPnlCents).sum() / (double) closingTrades);
    }

    /** Longest run of losing closing fills in a row. */
    public int maxConsecutiveLosses() {
        int run = 0;
        int longest = 0;
        for (FillRecord fill : fills) {
            if (fill.realizedPnlCents() < 0) {
                longest = Math.max(longest, ++run);
            } else if (fill.realizedPnlCents() > 0) {
                run = 0;
            }
        }
        return longest;
    }

    /** Spread, slippage and commissions paid, in cents. */
    public long totalCostsCents() {
        return fills.stream().mapToLong(FillRecord::costCents).sum();
    }

    /**
     * This report cut down to the bars from {@code from} to {@code to}
     * inclusive, as if the account had started that day with the equity it had
     * at the previous close. The strategy still learned from everything before,
     * so this measures it on a stretch of data it was never scored on: use it
     * for validation and out-of-sample test periods.
     */
    public BacktestReport window(LocalDate from, LocalDate to) {
        long baseline = startingCashCents;
        long baseClose = 0;
        List<EquityPoint> slice = new ArrayList<>();
        for (EquityPoint p : equityCurve) {
            if (p.date().isBefore(from)) {
                baseline = p.equityCents();
                baseClose = p.closeCents();
            } else if (!p.date().isAfter(to)) {
                slice.add(p);
            }
        }
        if (slice.isEmpty()) {
            throw new IllegalArgumentException("no bars between " + from + " and " + to);
        }
        if (baseClose == 0) {
            baseClose = slice.get(0).closeCents();
        }
        // Drawdown measured from the window's own peak, starting at its opening equity.
        List<EquityPoint> curve = new ArrayList<>();
        long peak = baseline;
        double maxDrawdown = 0;
        for (EquityPoint p : slice) {
            peak = Math.max(peak, p.equityCents());
            double drawdown = peak == 0 ? 0 : (peak - p.equityCents()) * 100.0 / peak;
            maxDrawdown = Math.max(maxDrawdown, drawdown);
            curve.add(new EquityPoint(p.date(), p.closeCents(), p.equityCents(), drawdown));
        }
        List<FillRecord> inWindow = fills.stream()
                .filter(f -> !f.date().isBefore(from) && !f.date().isAfter(to)).toList();
        int closing = (int) inWindow.stream().filter(f -> f.realizedPnlCents() != 0).count();
        int winning = (int) inWindow.stream().filter(f -> f.realizedPnlCents() > 0).count();
        long finalEquity = curve.get(curve.size() - 1).equityCents();
        long lastClose = curve.get(curve.size() - 1).closeCents();
        return new BacktestReport(strategy, symbol, slice.get(0).date(), slice.get(slice.size() - 1).date(), baseline,
                finalEquity, baseline == 0 ? 0 : (finalEquity - baseline) * 100.0 / baseline,
                baseClose == 0 ? 0 : (lastClose - baseClose) * 100.0 / baseClose, maxDrawdown, closing, winning,
                curve, inWindow);
    }

    public String summary() {
        return String.format(Locale.US, """
                Strategy        %s on %s
                Period          %s to %s (%d bars)
                Starting cash   $%s
                Final equity    $%s
                Total return    %+.2f%%   (buy and hold %+.2f%%)
                Max drawdown    %.2f%%
                Win rate        %.1f%%  (%d of %d closing trades)
                Fills           %d
                Sharpe ratio    %.2f  (annualized, daily returns)
                Profit factor   %s
                Avg closing P&L $%s   (max %d losses in a row)
                Trading costs   $%s""",
                strategy, symbol, from, to, equityCurve.size(), Prices.format(startingCashCents),
                Prices.format(finalEquityCents), totalReturnPercent, buyAndHoldReturnPercent, maxDrawdownPercent,
                winRatePercent(), winningTrades, closingTrades, fills.size(), sharpeRatio(),
                profitFactorText(), Prices.format(averageClosingPnlCents()), maxConsecutiveLosses(),
                Prices.format(totalCostsCents()));
    }

    /** Profit factor for tables: "n/a" when nothing was closed, "no losses" when nothing lost. */
    public String profitFactorText() {
        if (closingTrades == 0) {
            return "n/a";
        }
        double factor = profitFactor();
        return Double.isInfinite(factor) ? "no losses" : String.format(Locale.US, "%.2f", factor);
    }

    /** Writes {@code <prefix>-equity.csv} and {@code <prefix>-fills.csv}; returns both paths. */
    public List<Path> writeCsv(Path directory, String prefix) throws IOException {
        Files.createDirectories(directory);
        List<String> equity = new ArrayList<>();
        equity.add("date,close,equity,drawdown_percent");
        equityCurve.forEach(p -> equity.add(String.format(Locale.US, "%s,%s,%s,%.4f", p.date(),
                Prices.format(p.closeCents()), Prices.format(p.equityCents()), p.drawdownPercent())));
        List<String> trades = new ArrayList<>();
        trades.add("date,side,quantity,price,realized_pnl,costs");
        fills.forEach(f -> trades.add(f.date() + "," + f.side() + "," + f.quantity() + ","
                + Prices.format(f.priceCents()) + "," + Prices.format(f.realizedPnlCents()) + ","
                + Prices.format(f.costCents())));
        Path equityFile = directory.resolve(prefix + "-equity.csv");
        Path fillsFile = directory.resolve(prefix + "-fills.csv");
        Files.write(equityFile, equity);
        Files.write(fillsFile, trades);
        return List.of(equityFile, fillsFile);
    }
}
