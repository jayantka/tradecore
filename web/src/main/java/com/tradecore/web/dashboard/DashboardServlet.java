package com.tradecore.web.dashboard;

import com.tradecore.web.leaderboard.LeaderboardService;
import com.tradecore.web.leaderboard.LeaderboardService.Entry;
import com.tradecore.web.market.MarketFeed;
import com.tradecore.web.market.MarketService;
import com.tradecore.web.market.MarketService.QuoteView;
import com.tradecore.web.market.TradeStore;
import com.tradecore.web.market.TradeStore.TradeRow;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The HTML market dashboard at {@code /dashboard}. The servlet renders the
 * page with the current tickers, leaderboard and recent trades filled in, so
 * it is complete on first load; a script in the page then refreshes it from
 * the JSON API every second.
 *
 * <p>Registered in {@link DashboardConfig}, which hands it its services.
 */
public class DashboardServlet extends HttpServlet {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final transient MarketService market;
    private final transient LeaderboardService leaderboard;
    private final transient MarketFeed feed;
    private final transient TradeStore store;
    private final String template;

    public DashboardServlet(MarketService market, LeaderboardService leaderboard, MarketFeed feed,
            TradeStore store) {
        this.market = market;
        this.leaderboard = leaderboard;
        this.feed = feed;
        this.store = store;
        this.template = loadTemplate();
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        List<QuoteView> quotes = market.quotes();
        String symbol = selected(request.getParameter("symbol"), quotes);
        boolean live = feed.connected();
        boolean db = store.available();

        String page = render(template, Map.of(
                "exchangeClass", live ? " ok" : "",
                "exchangeText", escape(live ? "Exchange " + feed.address() : "Exchange offline"),
                "dbClass", db ? " ok" : "",
                "dbText", db ? "Database" : "No database",
                "tickers", tickers(quotes, symbol),
                "leaders", leaders(leaderboard.leaderboard(20)),
                "trades", trades(market.recentTrades(null, 30)),
                "symbol", escape(symbol),
                "symbolJson", "\"" + symbol + "\""));

        response.setContentType("text/html;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write(page);
    }

    /** The requested symbol if it is listed, else the first one. Only listed symbols reach the page script. */
    static String selected(String requested, List<QuoteView> quotes) {
        for (QuoteView q : quotes) {
            if (q.symbol().equals(requested)) {
                return q.symbol().matches("[A-Za-z0-9._-]+") ? q.symbol() : "";
            }
        }
        return quotes.isEmpty() || !quotes.get(0).symbol().matches("[A-Za-z0-9._-]+") ? "" : quotes.get(0).symbol();
    }

    static String tickers(List<QuoteView> quotes, String symbol) {
        StringBuilder html = new StringBuilder();
        for (QuoteView q : quotes) {
            String change = q.openCents() == 0 ? "" : signed(q.changeCents())
                    + String.format(Locale.US, " (%+.2f%%)", q.changePercent());
            html.append("<button class=\"ticker").append(q.symbol().equals(symbol) ? " selected" : "")
                    .append("\" data-symbol=\"").append(escape(q.symbol())).append("\">")
                    .append("<div class=\"top\"><span class=\"sym\">").append(escape(q.symbol())).append("</span>")
                    .append("<span class=\"num ").append(tone(q.changeCents())).append("\">").append(change)
                    .append("</span></div>")
                    .append("<div class=\"last num\">").append(money(q.lastCents())).append("</div>")
                    .append("<div class=\"meta num\"><span>").append(money(q.bidCents())).append(" × ")
                    .append(money(q.askCents())).append("</span><span>vol ")
                    .append(String.format(Locale.US, "%,d", q.volume())).append("</span></div></button>");
        }
        return html.toString();
    }

    static String leaders(List<Entry> entries) {
        if (entries.isEmpty()) {
            return "<tr class=\"placeholder\"><td colspan=\"4\">No trades yet</td></tr>";
        }
        StringBuilder html = new StringBuilder();
        for (Entry e : entries) {
            html.append("<tr><td class=\"rank num\">").append(e.rank()).append("</td>")
                    .append("<td class=\"trader\" title=\"").append(escape(e.traderId())).append("\">")
                    .append(escape(e.traderId())).append("</td>")
                    .append("<td class=\"num ").append(tone(e.pnlCents())).append("\">").append(signed(e.pnlCents()))
                    .append("</td><td class=\"num muted\">").append(String.format(Locale.US, "%,d", e.trades()))
                    .append("</td></tr>");
        }
        return html.toString();
    }

    static String trades(List<TradeRow> trades) {
        if (trades.isEmpty()) {
            return "<tr class=\"placeholder\"><td colspan=\"4\">No trades yet</td></tr>";
        }
        StringBuilder html = new StringBuilder();
        for (TradeRow t : trades) {
            html.append("<tr><td class=\"num muted\">").append(TIME.format(Instant.ofEpochMilli(t.timestampMillis())))
                    .append("</td><td>").append(escape(t.symbol())).append("</td>")
                    .append("<td class=\"num\">").append(money(t.priceCents())).append("</td>")
                    .append("<td class=\"num\">").append(String.format(Locale.US, "%,d", t.quantity()))
                    .append("</td></tr>");
        }
        return html.toString();
    }

    static String money(long cents) {
        if (cents == 0) {
            return "—";
        }
        return (cents < 0 ? "-$" : "$") + String.format(Locale.US, "%,.2f", Math.abs(cents) / 100.0);
    }

    static String signed(long cents) {
        String sign = cents > 0 ? "+" : cents < 0 ? "-" : "";
        return sign + "$" + String.format(Locale.US, "%,.2f", Math.abs(cents) / 100.0);
    }

    static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    private static String tone(long value) {
        return value > 0 ? "up" : value < 0 ? "down" : "muted";
    }

    /** Replaces each {@code {{name}}} in one pass, so a value can never introduce another placeholder. */
    static String render(String template, Map<String, String> values) {
        StringBuilder out = new StringBuilder(template.length() + 8_192);
        int i = 0;
        while (i < template.length()) {
            int open = template.indexOf("{{", i);
            int close = open < 0 ? -1 : template.indexOf("}}", open);
            if (open < 0 || close < 0) {
                out.append(template, i, template.length());
                break;
            }
            String name = template.substring(open + 2, close);
            out.append(template, i, open);
            out.append(values.getOrDefault(name, template.substring(open, close + 2)));
            i = close + 2;
        }
        return out.toString();
    }

    private static String loadTemplate() {
        try (InputStream in = DashboardServlet.class.getResourceAsStream("/dashboard/dashboard.html")) {
            if (in == null) {
                throw new IllegalStateException("dashboard/dashboard.html is missing from the classpath");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
