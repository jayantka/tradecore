package com.tradecore.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ExchangeConfigTest {

    @TempDir
    Path dir;

    @Test
    void symbolsFileSetsTheListingInFileOrder() throws Exception {
        Path file = write("# comment\n\nmsft, 418.20\nAAPL,234.50\nBRK.B,450\n");
        ExchangeConfig config = ExchangeConfig.fromArgs(new String[] {"--symbols", file.toString(), "--port", "0"});

        assertEquals(List.of("MSFT", "AAPL", "BRK.B"), config.symbols(), "upper-cased, in file order");
        assertEquals(418_20L, config.referencePricesCents().get("MSFT"));
        assertEquals(450_00L, config.referencePricesCents().get("BRK.B"));
        assertEquals(Map.of("MSFT", 1_000L, "AAPL", 1_000L, "BRK.B", 1_000L), config.startingHoldings());
    }

    @Test
    void badLinesAreReportedWithTheirLineNumber() throws Exception {
        assertMessage("AAPL,234.50\nAAPL,1\n", "line 2", "listed twice");
        assertMessage("AAPL\n", "line 1", "SYMBOL,PRICE");
        assertMessage("AAPL,0\n", "line 1", "positive");
        assertMessage("TOO-LONG-NAME,5\n", "line 1", "symbol");
        assertMessage("# nothing\n", "lists no symbols");
    }

    @Test
    void matcherThreadsDefaultToAutomaticAndCanBeSet() throws Exception {
        assertEquals(ExchangeConfig.AUTO_THREADS, ExchangeConfig.fromArgs(new String[0]).matcherThreads());
        assertEquals(3, ExchangeConfig.fromArgs(new String[] {"--matcher-threads", "3"}).matcherThreads());
        assertThrows(IllegalArgumentException.class,
                () -> ExchangeConfig.fromArgs(new String[] {"--matcher-threads", "0"}));
    }

    @Test
    void bundledSymbolsFileIsValid() throws Exception {
        Path bundled = Path.of("..", "data", "symbols.csv");
        if (Files.exists(bundled)) {
            assertTrue(ExchangeConfig.readSymbols(bundled).size() >= 4);
        }
    }

    private void assertMessage(String content, String... parts) throws Exception {
        Path file = write(content);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ExchangeConfig.readSymbols(file));
        for (String part : parts) {
            assertTrue(e.getMessage().contains(part), e.getMessage());
        }
    }

    private Path write(String content) throws Exception {
        Path file = Files.createTempFile(dir, "symbols", ".csv");
        Files.writeString(file, content);
        return file;
    }
}
