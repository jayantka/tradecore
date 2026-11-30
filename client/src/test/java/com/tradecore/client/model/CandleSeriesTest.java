package com.tradecore.client.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.tradecore.client.model.CandleSeries.Candle;
import java.util.List;
import org.junit.jupiter.api.Test;

class CandleSeriesTest {

    @Test
    void groupsTradesIntoBuckets() {
        CandleSeries series = new CandleSeries(5_000, 10);
        series.add(10_000, 100, 1);
        series.add(11_000, 105, 2);
        series.add(12_000, 98, 3);
        series.add(14_999, 101, 4);
        series.add(15_000, 102, 5);

        List<Candle> candles = series.candles();
        assertEquals(2, candles.size());
        assertEquals(new Candle(10_000, 100, 105, 98, 101, 10), candles.get(0));
        assertEquals(new Candle(15_000, 102, 102, 102, 102, 5), candles.get(1));
    }

    @Test
    void dropsOldestCandlesAndLateTrades() {
        CandleSeries series = new CandleSeries(1_000, 2);
        series.add(0, 1, 1);
        series.add(1_000, 2, 1);
        series.add(2_000, 3, 1);
        series.add(500, 9, 1);
        List<Candle> candles = series.candles();
        assertEquals(2, candles.size());
        assertEquals(1_000, candles.get(0).startMillis());
        assertEquals(3, candles.get(1).close());
    }
}
