package com.tradecore.bots.backtest;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Loads daily bars from CSV with a header row. Accepts the common export
 * layout {@code Date,Open,High,Low,Close[,Adj Close],Volume} (Yahoo Finance and
 * others); column order does not matter, names are matched case-insensitively.
 */
public final class CsvBars {

    private CsvBars() {
    }

    public static List<HistoricalBar> load(Path csv) throws IOException {
        try (Stream<String> lines = Files.lines(csv)) {
            var it = lines.iterator();
            if (!it.hasNext()) {
                throw new IOException(csv + " is empty");
            }
            List<String> header = Arrays.stream(it.next().split(","))
                    .map(h -> h.trim().toLowerCase(Locale.ROOT)).toList();
            int date = column(header, "date", csv);
            int open = column(header, "open", csv);
            int high = column(header, "high", csv);
            int low = column(header, "low", csv);
            int close = column(header, "close", csv);
            int volume = header.indexOf("volume");

            Iterable<String> rest = () -> it;
            return java.util.stream.StreamSupport.stream(rest.spliterator(), false)
                    .map(String::trim)
                    .filter(line -> !line.isEmpty())
                    .map(line -> line.split(","))
                    .filter(cells -> !Arrays.asList(cells).contains("null"))
                    .map(cells -> new HistoricalBar(LocalDate.parse(cells[date].trim()),
                            cents(cells[open]), cents(cells[high]), cents(cells[low]), cents(cells[close]),
                            volume >= 0 ? (long) Double.parseDouble(cells[volume].trim()) : 0))
                    .sorted((a, b) -> a.date().compareTo(b.date()))
                    .toList();
        }
    }

    /** Dollars with any number of decimals, rounded to the nearest cent. */
    static long cents(String dollars) {
        return new BigDecimal(dollars.trim()).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }

    private static int column(List<String> header, String name, Path csv) throws IOException {
        int index = header.indexOf(name);
        if (index < 0) {
            throw new IOException(csv + " has no '" + name + "' column; header is " + header);
        }
        return index;
    }
}
