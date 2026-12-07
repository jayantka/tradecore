package com.tradecore.web.dashboard;

import com.tradecore.web.leaderboard.LeaderboardService;
import com.tradecore.web.market.MarketFeed;
import com.tradecore.web.market.MarketService;
import com.tradecore.web.market.TradeStore;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Registers the dashboard servlet at /dashboard, built with its services injected by Spring. */
@Configuration
public class DashboardConfig {

    @Bean
    public ServletRegistrationBean<DashboardServlet> dashboardServlet(MarketService market,
            LeaderboardService leaderboard, MarketFeed feed, TradeStore store) {
        ServletRegistrationBean<DashboardServlet> registration = new ServletRegistrationBean<>(
                new DashboardServlet(market, leaderboard, feed, store), "/dashboard");
        registration.setName("dashboard");
        return registration;
    }
}
