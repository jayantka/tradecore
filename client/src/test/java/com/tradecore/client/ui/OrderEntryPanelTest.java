package com.tradecore.client.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.Side;
import org.junit.jupiter.api.Test;

/** The plain-English sentences the order ticket shows a first-time trader. */
class OrderEntryPanelTest {

    @Test
    void limitBuyAtOrAboveTheLastPriceProbablyFillsNow() {
        String text = OrderEntryPanel.explain(Side.BUY, false, 100, 240_00, 234_50);
        assertTrue(text.contains("buys 100 shares at $240.00 or less"), text);
        assertTrue(text.contains("probably fill right away"), text);
        assertTrue(text.contains("Up to $24,000.00 of your cash is held"), text);
    }

    @Test
    void limitSellAboveTheLastPriceWaitsInTheBook() {
        String text = OrderEntryPanel.explain(Side.SELL, false, 1, 240_00, 234_50);
        assertTrue(text.contains("sells 1 share at $240.00 or more"), text);
        assertTrue(text.contains("wait in the order book until a buyer"), text);
        assertTrue(text.contains("The 1 share is held until it fills"), text);
    }

    @Test
    void marketOrdersGiveAnEstimateAndSayWhatHappensWithNoOneToTradeWith() {
        String text = OrderEntryPanel.explain(Side.BUY, true, 10, 0, 234_50);
        assertTrue(text.contains("about $2,345.00"), text);
        assertTrue(text.contains("If nobody is selling, the order is cancelled"), text);
    }

    @Test
    void summaryCoversBothSides() {
        String text = OrderEntryPanel.summary(false, 100, 240_00, 234_50);
        assertTrue(text.contains("<b>Buy</b> pays at most $24,000.00"), text);
        assertTrue(text.contains("<b>Sell</b> gets at least $24,000.00"), text);
        assertTrue(OrderEntryPanel.summary(true, 10, 0, 234_50).contains("about $2,345.00"));
    }
}
