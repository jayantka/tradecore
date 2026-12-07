package com.tradecore.bots.backtest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BacktesterTest {

    private static HistoricalBar bar(int day, long open, long high, long low, long close) {
        return new HistoricalBar(LocalDate.of(2024, 1, day), open, high, low, close, 1_000);
    }

    /** Buys 10 on the first bar, sells everything on the given bar index. */
    private static TradingStrategy buyThenSellAt(int sellAt) {
        return new TradingStrategy() {
            private int seen;

            @Override
            public String name() {
                return "test";
            }

            @Override
            public String symbol() {
                return "X";
            }

            @Override
            public void onTick(MarketTick tick, OrderSink orders) {
                if (seen == 0) {
                    orders.buyMarket("X", 10);
                } else if (seen == sellAt) {
                    orders.sellMarket("X", orders.position("X"));
                }
                seen++;
            }
        };
    }

    private final List<HistoricalBar> bars = List.of(
            bar(1, 1_000, 1_000, 1_000, 1_000),
            bar(2, 1_100, 1_200, 1_050, 1_200),
            bar(3, 1_200, 1_200, 900, 900),
            bar(4, 950, 1_400, 950, 1_400),
            bar(5, 1_500, 1_500, 1_500, 1_500));

    @Test
    void marketOrdersFillAtTheNextOpenNotTheSignalClose() {
        BacktestReport report = new Backtester(100_000).run(buyThenSellAt(3), bars);
        assertEquals(1_100, report.fills().get(0).priceCents());
        assertEquals(1_500, report.fills().get(1).priceCents());
        assertEquals(10 * 400, report.fills().get(1).realizedPnlCents());
        assertEquals(104_000, report.finalEquityCents());
        assertEquals(4.0, report.totalReturnPercent(), 1e-9);
        assertEquals(50.0, report.buyAndHoldReturnPercent(), 1e-9);
        assertEquals(1, report.closingTrades());
        assertEquals(100.0, report.winRatePercent(), 1e-9);
    }

    @Test
    void drawdownIsMeasuredFromThePeak() {
        BacktestReport report = new Backtester(100_000).run(buyThenSellAt(3), bars);
        // Peak equity 101,000 on day 2, trough 98,000 on day 3.
        assertEquals(3_000 * 100.0 / 101_000, report.maxDrawdownPercent(), 1e-9);
    }

    @Test
    void limitOrdersFillOnlyWhenTheRangeReachesThem() {
        TradingStrategy limitBuyer = new TradingStrategy() {
            private boolean sent;

            @Override
            public String name() {
                return "limit";
            }

            @Override
            public String symbol() {
                return "X";
            }

            @Override
            public void onTick(MarketTick tick, OrderSink orders) {
                if (!sent) {
                    orders.buyLimit("X", 5, 950);
                    sent = true;
                }
            }
        };
        BacktestReport report = new Backtester(100_000).run(limitBuyer, bars);
        assertEquals(1, report.fills().size());
        assertEquals(LocalDate.of(2024, 1, 3), report.fills().get(0).date());
        assertEquals(950, report.fills().get(0).priceCents());
    }

    @Test
    void writesEquityAndFillReports(@TempDir Path dir) throws IOException {
        BacktestReport report = new Backtester(100_000).run(buyThenSellAt(3), bars);
        List<Path> files = report.writeCsv(dir, "x");
        List<String> equity = Files.readAllLines(files.get(0));
        assertEquals("date,close,equity,drawdown_percent", equity.get(0));
        assertEquals(6, equity.size());
        assertEquals(3, Files.readAllLines(files.get(1)).size());
        assertTrue(report.summary().contains("Win rate"));
    }

    @Test
    void loadsYahooStyleCsvInAnyOrder(@TempDir Path dir) throws IOException {
        Path csv = dir.resolve("X.csv");
        Files.write(csv, List.of(
                "Date,Open,High,Low,Close,Adj Close,Volume",
                "2024-01-03,101.5,102,100.25,101.987654,101.9,2000",
                "2024-01-02,100,101,99.5,100.5,100.4,1500",
                "2024-01-04,null,null,null,null,null,null",
                ""));
        List<HistoricalBar> loaded = CsvBars.load(csv);
        assertEquals(2, loaded.size());
        assertEquals(LocalDate.of(2024, 1, 2), loaded.get(0).date());
        assertEquals(10_199, loaded.get(1).close());
        assertEquals(1_500, loaded.get(0).volume());
    }
}
