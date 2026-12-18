package com.tradecore.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class CompanyNamesTest {

    @Test
    void knownSymbolsHaveNamesAndUnknownOnesShowTheTickerAlone() {
        assertEquals("Apple", CompanyNames.of("AAPL"));
        assertEquals("AAPL  ·  Apple", CompanyNames.label("AAPL"));
        assertEquals("", CompanyNames.of("ZZZZ"));
        assertEquals("ZZZZ", CompanyNames.label("ZZZZ"));
    }

    @Test
    void everySymbolInTheBundledListHasAName() throws Exception {
        Path symbols = Path.of("..", "data", "symbols.csv");
        if (!Files.exists(symbols)) {
            return; // only checkable from inside the repository
        }
        for (String line : Files.readAllLines(symbols)) {
            if (!line.isBlank() && !line.startsWith("#")) {
                String symbol = line.split(",")[0].strip();
                assertEquals(false, CompanyNames.of(symbol).isEmpty(), symbol + " has no company name");
            }
        }
    }
}
