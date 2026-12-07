package com.tradecore.web.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.tradecore.web.market.MarketService.QuoteView;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class DashboardServletTest {

    private static QuoteView quote(String symbol) {
        return new QuoteView(symbol, 0, 0, 0, 0, 0, 0, 0, false);
    }

    @Test
    void onlyListedSymbolsAreSelected() {
        List<QuoteView> quotes = List.of(quote("AAPL"), quote("MSFT"));
        assertEquals("MSFT", DashboardServlet.selected("MSFT", quotes));
        assertEquals("AAPL", DashboardServlet.selected("\"</script><script>alert(1)//", quotes));
        assertEquals("AAPL", DashboardServlet.selected(null, quotes));
        assertEquals("", DashboardServlet.selected("AAPL", List.of()));
    }

    @Test
    void renderFillsPlaceholdersOnce() {
        assertEquals("a {{y}} b {{z}}", DashboardServlet.render("a {{x}} b {{z}}", Map.of("x", "{{y}}")));
    }

    @Test
    void formatsMoney() {
        assertEquals("$1,234.50", DashboardServlet.money(123_450));
        assertEquals("—", DashboardServlet.money(0));
        assertEquals("-$2.00", DashboardServlet.signed(-200));
        assertEquals("+$0.05", DashboardServlet.signed(5));
    }
}
