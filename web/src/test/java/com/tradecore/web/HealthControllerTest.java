package com.tradecore.web;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.tradecore.web.market.MarketFeed;
import com.tradecore.web.market.TradeStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(HealthController.class)
class HealthControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private MarketFeed feed;

    @MockitoBean
    private TradeStore store;

    @Test
    void healthShowsExchangeAndDatabase() throws Exception {
        when(feed.connected()).thenReturn(true);
        when(feed.address()).thenReturn("localhost:9090");
        when(store.available()).thenReturn(false);
        when(store.path()).thenReturn("/tmp/tradecore.db");
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.exchange.connected").value(true))
                .andExpect(jsonPath("$.database.found").value(false));
    }

    @Test
    void rootRedirectsToTheDashboard() throws Exception {
        mvc.perform(get("/")).andExpect(redirectedUrl("/dashboard"));
    }
}
