package com.tradecore.web.market;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.tradecore.web.market.MarketService.Candle;
import com.tradecore.web.market.TradeStore.TradeRow;
import java.util.List;
import org.junit.jupiter.api.Test;

class CandlesTest {

    private static TradeRow trade(long id, long price, long qty, long millis) {
        return new TradeRow(id, "X", "a", "b", price, qty, millis);
    }

    @Test
    void groupsTradesIntoBars() {
        List<Candle> candles = MarketService.toCandles(List.of(
                trade(1, 100, 1, 10_000), trade(2, 105, 2, 12_000), trade(3, 98, 3, 14_999),
                trade(4, 101, 4, 15_000)), 5_000);
        assertEquals(List.of(new Candle(10_000, 100, 105, 98, 98, 6), new Candle(15_000, 101, 101, 101, 101, 4)),
                candles);
    }

    @Test
    void noTradesNoBars() {
        assertEquals(List.of(), MarketService.toCandles(List.of(), 5_000));
    }
}
