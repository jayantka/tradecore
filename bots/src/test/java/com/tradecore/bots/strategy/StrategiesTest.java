package com.tradecore.bots.strategy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.tradecore.bots.MarketTick;
import com.tradecore.bots.RecordingSink;
import com.tradecore.bots.RecordingSink.Order;
import java.util.List;
import org.junit.jupiter.api.Test;

class StrategiesTest {

    private static MarketTick tick(long price) {
        return new MarketTick("X", 0, price, price - 1, price + 1);
    }

    @Test
    void crossoverBuysOnUpCrossAndExitsOnDownCross() {
        MovingAverageCrossover ma = new MovingAverageCrossover("X", 2, 4, 100);
        RecordingSink sink = new RecordingSink(true);
        for (long p : new long[] {100, 99, 98, 97, 96}) {
            ma.onTick(tick(p), sink);
        }
        assertTrue(sink.orders.isEmpty(), "falling prices: no buy yet");
        for (long p : new long[] {100, 110}) {
            ma.onTick(tick(p), sink);
        }
        assertEquals(List.of(new Order(1, "BUY_MKT", 100, 0)), sink.orders);
        for (long p : new long[] {90, 80}) {
            ma.onTick(tick(p), sink);
        }
        assertEquals(new Order(2, "SELL_MKT", 100, 0), sink.orders.get(1));
        assertEquals(0, sink.position);
    }

    @Test
    void crossoverRejectsBadWindows() {
        assertThrows(IllegalArgumentException.class, () -> new MovingAverageCrossover("X", 5, 5, 1));
    }

    @Test
    void marketMakerQuotesBothSidesAndRequotes() {
        MarketMaker mm = new MarketMaker("X", 50, 500, 2);
        RecordingSink sink = new RecordingSink(false);
        mm.onTick(tick(1000), sink);
        assertEquals(List.of(new Order(1, "BUY_LMT", 50, 999), new Order(2, "SELL_LMT", 50, 1001)), sink.orders);
        mm.onTick(tick(1002), sink);
        assertEquals(2, sink.orders.size(), "waits two ticks before requoting");
        mm.onTick(tick(1004), sink);
        assertEquals(List.of(1L, 2L), sink.cancels);
        assertEquals(new Order(3, "BUY_LMT", 50, 1003), sink.orders.get(2));
    }

    @Test
    void marketMakerQuotesAroundTheLastPriceWhenTheBookIsEmpty() {
        MarketMaker mm = new MarketMaker("X", 50, 500, 1);
        RecordingSink sink = new RecordingSink(false);
        mm.onTick(new com.tradecore.bots.MarketTick("X", 0, 23_450, 0, 0), sink); // half spread: 0.05% = 11 cents
        assertEquals(List.of(new Order(1, "BUY_LMT", 50, 23_439), new Order(2, "SELL_LMT", 50, 23_461)), sink.orders);
        mm.onTick(new com.tradecore.bots.MarketTick("X", 1, 23_450, 23_440, 0), sink); // re-centres on the last trade
        assertEquals(new Order(3, "BUY_LMT", 50, 23_439), sink.orders.get(2));
        assertEquals(new Order(4, "SELL_LMT", 50, 23_461), sink.orders.get(3));
        mm.onTick(new com.tradecore.bots.MarketTick("X", 2, 0, 0, 0), sink);
        assertEquals(4, sink.orders.size(), "no price at all: no quotes");
    }

    @Test
    void marketMakerCancelsAPartlyFilledQuoteWhenItRequotes() {
        MarketMaker mm = new MarketMaker("X", 100, 500, 1);
        RecordingSink sink = new RecordingSink(false);
        mm.onTick(tick(1000), sink); // bid #1, ask #2
        mm.onFill(new com.tradecore.bots.Fill("X", com.tradecore.common.model.Side.BUY, 60, 999, 1, 0), sink);
        mm.onFill(new com.tradecore.bots.Fill("X", com.tradecore.common.model.Side.SELL, 100, 1001, 2, 0), sink);
        mm.onTick(tick(1000), sink);
        assertEquals(List.of(1L), sink.cancels, "the 40 unfilled shares of bid #1 are cancelled; ask #2 is gone");
        mm.onFill(new com.tradecore.bots.Fill("X", com.tradecore.common.model.Side.BUY, 60, 999, 3, 0), sink);
        mm.onFill(new com.tradecore.bots.Fill("X", com.tradecore.common.model.Side.BUY, 40, 999, 3, 0), sink);
        mm.onTick(tick(1000), sink);
        assertEquals(List.of(1L, 4L), sink.cancels, "fully filled bid #3 is not cancelled; open ask #4 is");
    }

    @Test
    void marketMakerStopsBuyingAtInventoryLimit() {
        MarketMaker mm = new MarketMaker("X", 50, 100, 1);
        RecordingSink sink = new RecordingSink(false);
        sink.position = 100;
        mm.onTick(tick(1000), sink);
        assertEquals(List.of(new Order(1, "SELL_LMT", 50, 1001)), sink.orders);
    }

    @Test
    void noiseTraderStaysWithinPositionLimit() {
        NoiseTrader noise = new NoiseTrader("X", 1.0, 100, 300, 5);
        RecordingSink sink = new RecordingSink(true);
        for (int i = 0; i < 2_000; i++) {
            noise.onTick(tick(1000), sink);
            assertTrue(Math.abs(sink.position) <= 300, "position " + sink.position);
        }
        assertTrue(sink.orders.size() > 500);
    }
}
