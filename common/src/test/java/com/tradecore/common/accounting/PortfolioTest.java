package com.tradecore.common.accounting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.common.model.Side;
import org.junit.jupiter.api.Test;

class PortfolioTest {

    private final Portfolio portfolio = new Portfolio(1_000_000);

    @Test
    void buyingMovesCashIntoAPosition() {
        portfolio.applyFill("AAPL", Side.BUY, 10, 10_000);
        assertEquals(900_000, portfolio.cashCents());
        assertEquals(1_000_000, portfolio.equityCents());
        PositionView p = portfolio.positions().get(0);
        assertEquals(10, p.quantity());
        assertEquals(10_000, p.avgCostCents());
    }

    @Test
    void averagesCostAcrossBuys() {
        portfolio.applyFill("AAPL", Side.BUY, 10, 10_000);
        portfolio.applyFill("AAPL", Side.BUY, 10, 12_000);
        assertEquals(11_000, portfolio.positions().get(0).avgCostCents());
    }

    @Test
    void partialSellRealizesProfitOnTheSoldShares() {
        portfolio.applyFill("AAPL", Side.BUY, 10, 10_000);
        portfolio.applyFill("AAPL", Side.SELL, 4, 12_500);
        PositionView p = portfolio.positions().get(0);
        assertEquals(6, p.quantity());
        assertEquals(10_000, p.avgCostCents());
        assertEquals(4 * 2_500, p.realizedPnlCents());
    }

    @Test
    void markingUpdatesUnrealizedAndEquity() {
        portfolio.applyFill("AAPL", Side.BUY, 10, 10_000);
        portfolio.mark("AAPL", 9_000);
        assertEquals(-10_000, portfolio.unrealizedPnlCents());
        assertEquals(990_000, portfolio.equityCents());
        assertEquals(-10_000, portfolio.totalPnlCents());
    }

    @Test
    void sellingThroughZeroOpensAShort() {
        portfolio.applyFill("AAPL", Side.BUY, 5, 10_000);
        portfolio.applyFill("AAPL", Side.SELL, 8, 11_000);
        PositionView p = portfolio.positions().get(0);
        assertEquals(-3, p.quantity());
        assertEquals(11_000, p.avgCostCents());
        assertEquals(5 * 1_000, p.realizedPnlCents());
    }

    @Test
    void coveringAShortRealizesProfitWhenPriceFell() {
        portfolio.applyFill("TSLA", Side.SELL, 10, 20_000);
        portfolio.applyFill("TSLA", Side.BUY, 10, 18_000);
        assertEquals(20_000, portfolio.realizedPnlCents());
        assertEquals(0, portfolio.positions().get(0).quantity());
        assertEquals(1_020_000, portfolio.cashCents());
        assertEquals(portfolio.realizedPnlCents() + portfolio.unrealizedPnlCents(), portfolio.totalPnlCents());
    }

    @Test
    void startingSharesAreCostedAtTheFirstPriceSeen() {
        portfolio.addStartingShares("AAPL", 1_000);
        assertEquals(1_000, portfolio.quantity("AAPL"));
        assertEquals(1_000_000, portfolio.equityCents(), "no price yet");
        assertEquals(0, portfolio.totalPnlCents());

        portfolio.mark("AAPL", 20_000);
        assertEquals(1_000_000 + 1_000 * 20_000, portfolio.equityCents());
        assertEquals(20_000, portfolio.positions().get(0).avgCostCents());
        assertEquals(0, portfolio.totalPnlCents());

        portfolio.mark("AAPL", 20_100);
        assertEquals(1_000 * 100, portfolio.unrealizedPnlCents());
    }

    @Test
    void sellingStartingSharesIsNotAShort() {
        portfolio.addStartingShares("AAPL", 1_000);
        portfolio.applyFill("AAPL", Side.SELL, 100, 20_000); // first price seen: the fill
        assertEquals(900, portfolio.quantity("AAPL"));
        assertEquals(0, portfolio.realizedPnlCents());
        assertEquals(1_000_000 + 100 * 20_000, portfolio.cashCents());
        assertEquals(0, portfolio.totalPnlCents());
    }

    @Test
    void startingValueIsCashPlusStartingSharesAtTheirFirstPrice() {
        Portfolio p = new Portfolio(1_000_00);
        p.addStartingShares("AAPL", 10);
        p.addStartingShares("MSFT", 5);
        assertFalse(p.fullyPriced());
        p.mark("AAPL", 100_00);
        assertEquals(1_000_00 + 1_000_00, p.startingValueCents(), "MSFT has no price yet");
        p.mark("MSFT", 200_00);
        assertTrue(p.fullyPriced());
        assertEquals(1_000_00 + 1_000_00 + 1_000_00, p.startingValueCents());

        p.mark("AAPL", 110_00); // later moves change equity, not the starting value
        p.applyFill("MSFT", Side.SELL, 5, 210_00);
        assertEquals(3_000_00, p.startingValueCents());
        assertEquals(p.equityCents() - p.startingValueCents(), p.totalPnlCents(), "change since start = P&L");
    }
}
