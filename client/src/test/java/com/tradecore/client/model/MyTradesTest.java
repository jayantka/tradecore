package com.tradecore.client.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.tradecore.common.model.Side;
import org.junit.jupiter.api.Test;

class MyTradesTest {

    @Test
    void newestFillComesFirstWithItsValue() {
        MyTrades trades = new MyTrades();
        trades.add(new MyTrades.Fill(1_000, "AAPL", Side.BUY, 10, 234_50));
        trades.add(new MyTrades.Fill(2_000, "MSFT", Side.SELL, 2, 418_20));

        assertEquals(2, trades.size());
        assertEquals("MSFT", trades.rows().get(0).symbol());
        assertEquals(2_345_00, trades.rows().get(1).valueCents());
    }
}
