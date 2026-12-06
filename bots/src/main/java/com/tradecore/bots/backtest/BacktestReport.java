package com.tradecore.bots.backtest;

import com.tradecore.common.model.Prices;
import com.tradecore.common.model.Side;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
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

    /** One simulated fill; realized P&amp;L is non-zero only when it closed part of a position. */
    public record FillRecord(LocalDate date, Side side, long quantity, long priceCents, long realizedPnlCents) {
    }

    /** Share of position-reducing fills that made money, in percent; 0 when there were none. */
    public double winRatePercent() {
        return closingTrades == 0 ? 0 : winningTrades * 100.0 / closingTrades;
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
                Fills           %d""",
                strategy, symbol, from, to, equityCurve.size(), Prices.format(startingCashCents),
                Prices.format(finalEquityCents), totalReturnPercent, buyAndHoldReturnPercent, maxDrawdownPercent,
                winRatePercent(), winningTrades, closingTrades, fills.size());
    }

    /** Writes {@code <prefix>-equity.csv} and {@code <prefix>-fills.csv}; returns both paths. */
    public List<Path> writeCsv(Path directory, String prefix) throws IOException {
        Files.createDirectories(directory);
        List<String> equity = new ArrayList<>();
        equity.add("date,close,equity,drawdown_percent");
        equityCurve.forEach(p -> equity.add(String.format(Locale.US, "%s,%s,%s,%.4f", p.date(),
                Prices.format(p.closeCents()), Prices.format(p.equityCents()), p.drawdownPercent())));
        List<String> trades = new ArrayList<>();
        trades.add("date,side,quantity,price,realized_pnl");
        fills.forEach(f -> trades.add(f.date() + "," + f.side() + "," + f.quantity() + ","
                + Prices.format(f.priceCents()) + "," + Prices.format(f.realizedPnlCents())));
        Path equityFile = directory.resolve(prefix + "-equity.csv");
        Path fillsFile = directory.resolve(prefix + "-fills.csv");
        Files.write(equityFile, equity);
        Files.write(fillsFile, trades);
        return List.of(equityFile, fillsFile);
    }
}
