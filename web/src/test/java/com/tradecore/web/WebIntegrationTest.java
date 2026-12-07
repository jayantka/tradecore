package com.tradecore.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Runs the web app on a random port against a small SQLite file with the
 * exchange's tables, with the live exchange feed turned off.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "tradecore.exchange.enabled=false")
class WebIntegrationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long NOW = System.currentTimeMillis();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) throws Exception {
        Path db = Files.createTempDirectory("tradecore-web").resolve("exchange.db");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE traders (trader_id TEXT PRIMARY KEY, password_salt BLOB, password_hash BLOB,"
                    + " public_key BLOB, cash_cents INTEGER NOT NULL, created_millis INTEGER NOT NULL)");
            s.execute("CREATE TABLE holdings (trader_id TEXT NOT NULL, symbol TEXT NOT NULL,"
                    + " quantity INTEGER NOT NULL, PRIMARY KEY (trader_id, symbol))");
            s.execute("CREATE TABLE trades (trade_id INTEGER PRIMARY KEY, symbol TEXT NOT NULL,"
                    + " buy_order_id INTEGER NOT NULL, sell_order_id INTEGER NOT NULL, buyer_id TEXT NOT NULL,"
                    + " seller_id TEXT NOT NULL, price_cents INTEGER NOT NULL, quantity INTEGER NOT NULL,"
                    + " timestamp_millis INTEGER NOT NULL)");
            // alice buys 10 AAPL at $100.00 from <bob>, then sells 5 to him at $102.00. Last price: $102.00.
            s.execute("INSERT INTO traders VALUES ('alice', NULL, NULL, NULL, 99000000, 0),"
                    + " ('<bob>', NULL, NULL, NULL, 101000000, 0), ('idle', NULL, NULL, NULL, 100000000, 0)");
            s.execute("INSERT INTO holdings VALUES ('alice', 'AAPL', 1005), ('<bob>', 'AAPL', 995),"
                    + " ('idle', 'AAPL', 1000)");
            s.execute("INSERT INTO trades VALUES (1, 'AAPL', 11, 21, 'alice', '<bob>', 10000, 10, " + (NOW - 7_000)
                    + "), (2, 'AAPL', 22, 12, '<bob>', 'alice', 10200, 5, " + (NOW - 1_000) + ")");
        }
        registry.add("tradecore.db", db::toString);
    }

    @Autowired
    private TestRestTemplate http;

    private JsonNode get(String path) throws Exception {
        ResponseEntity<String> response = http.getForEntity(path, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return JSON.readTree(response.getBody());
    }

    @Test
    void leaderboardRanksTradersByTradingPnl() throws Exception {
        JsonNode rows = get("/api/leaderboard");
        assertThat(rows).hasSize(2); // 'idle' never traded
        // alice: paid $1,000.00, received $510.00, still holds 5 more shares at $102.00 = +$20.00
        assertThat(rows.get(0).get("traderId").asText()).isEqualTo("alice");
        assertThat(rows.get(0).get("pnlCents").asLong()).isEqualTo(2_000);
        assertThat(rows.get(0).get("equityCents").asLong()).isEqualTo(99_000_000 + 1_005 * 10_200);
        assertThat(rows.get(0).get("trades").asLong()).isEqualTo(2);
        assertThat(rows.get(1).get("pnlCents").asLong()).isEqualTo(-2_000);
    }

    @Test
    void quotesFallBackToTheDatabaseWithoutTheExchange() throws Exception {
        JsonNode quote = get("/api/quotes").get(0);
        assertThat(quote.get("symbol").asText()).isEqualTo("AAPL");
        assertThat(quote.get("lastCents").asLong()).isEqualTo(10_200);
        assertThat(quote.get("openCents").asLong()).isEqualTo(10_000);
        assertThat(quote.get("changePercent").asDouble()).isEqualTo(2.0);
        assertThat(quote.get("live").asBoolean()).isFalse();
    }

    @Test
    void tradesAndCandles() throws Exception {
        JsonNode trades = get("/api/trades?symbol=AAPL&limit=1");
        assertThat(trades).hasSize(1);
        assertThat(trades.get(0).get("tradeId").asLong()).isEqualTo(2);

        JsonNode candles = get("/api/candles/AAPL?seconds=60&count=5");
        long volume = 0;
        for (JsonNode candle : candles) {
            volume += candle.get("volume").asLong();
        }
        assertThat(volume).isEqualTo(15);
    }

    @Test
    void healthReportsBothSources() throws Exception {
        JsonNode health = get("/api/health");
        assertThat(health.get("status").asText()).isEqualTo("ok");
        assertThat(health.get("exchange").get("connected").asBoolean()).isFalse();
        assertThat(health.get("database").get("found").asBoolean()).isTrue();
    }

    @Test
    void dashboardServletRendersEscapedData() {
        ResponseEntity<String> page = http.getForEntity("/dashboard?symbol=AAPL", String.class);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(page.getHeaders().getContentType().toString()).startsWith("text/html");
        assertThat(page.getBody())
                .contains("data-symbol=\"AAPL\"", "$102.00", "alice", "&lt;bob&gt;")
                .doesNotContain("<bob>", "{{");
    }

    @Test
    void unknownBookIsNotFound() {
        assertThat(http.getForEntity("/api/book/AAPL", String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
