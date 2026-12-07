package com.tradecore.web;

import com.tradecore.web.market.MarketFeed;
import com.tradecore.web.market.TradeStore;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.view.RedirectView;

/** Status of the web layer and its two data sources, and the root redirect to the dashboard. */
@RestController
public class HealthController {

    private final MarketFeed feed;
    private final TradeStore store;

    public HealthController(MarketFeed feed, TradeStore store) {
        this.feed = feed;
        this.store = store;
    }

    @GetMapping("/api/health")
    public Map<String, Object> health() {
        return Map.of(
                "status", "ok",
                "exchange", Map.of("connected", feed.connected(), "address", feed.address()),
                "database", Map.of("found", store.available(), "path", store.path()));
    }

    @GetMapping("/")
    public RedirectView root() {
        return new RedirectView("/dashboard");
    }
}
