package com.tradecore.bots.backtest;

import com.tradecore.common.model.Prices;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Generates a synthetic daily price history (random walk with trending
 * regimes) so the backtester can be shown without downloading real data.
 * Clearly fake: the symbol is DEMO.
 */
public final class SampleData {

    private SampleData() {
    }

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args.length > 0 ? args[0] : "data/sample/DEMO-daily.csv").toAbsolutePath();
        write(out, LocalDate.of(2023, 1, 2), 756, 10_000, 2026);
        System.out.println("Wrote " + out);
    }

    public static void write(Path out, LocalDate start, int tradingDays, long startCents, long seed)
            throws IOException {
        Random random = new Random(seed);
        List<String> lines = new ArrayList<>();
        lines.add("Date,Open,High,Low,Close,Volume");
        double close = startCents / 100.0;
        double drift = 0;
        LocalDate day = start;
        for (int i = 0; i < tradingDays; i++) {
            while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
                day = day.plusDays(1);
            }
            if (i % 60 == 0) {
                drift = (random.nextDouble() - 0.45) * 0.004;
            }
            double open = close * (1 + random.nextGaussian() * 0.004);
            double next = open * (1 + drift + random.nextGaussian() * 0.015);
            double high = Math.max(open, next) * (1 + Math.abs(random.nextGaussian()) * 0.006);
            double low = Math.min(open, next) * (1 - Math.abs(random.nextGaussian()) * 0.006);
            long volume = 1_000_000 + random.nextInt(4_000_000);
            lines.add(day + "," + money(open) + "," + money(high) + "," + money(low) + "," + money(next) + ","
                    + volume);
            close = next;
            day = day.plusDays(1);
        }
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.write(out, lines);
    }

    private static String money(double dollars) {
        return Prices.format(Math.round(dollars * 100));
    }
}
