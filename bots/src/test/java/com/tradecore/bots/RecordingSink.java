package com.tradecore.bots;

import java.util.ArrayList;
import java.util.List;

/** Test double: records orders and, if asked, fills market orders instantly. */
public final class RecordingSink implements OrderSink {

    public record Order(long id, String kind, long quantity, long priceCents) {
    }

    public final List<Order> orders = new ArrayList<>();
    public final List<Long> cancels = new ArrayList<>();
    public long position;
    private final boolean fillMarketOrders;
    private long nextId = 1;

    public RecordingSink(boolean fillMarketOrders) {
        this.fillMarketOrders = fillMarketOrders;
    }

    private long record(String kind, long quantity, long price) {
        long id = nextId++;
        orders.add(new Order(id, kind, quantity, price));
        return id;
    }

    @Override
    public long buyMarket(String symbol, long quantity) {
        if (fillMarketOrders) {
            position += quantity;
        }
        return record("BUY_MKT", quantity, 0);
    }

    @Override
    public long sellMarket(String symbol, long quantity) {
        if (fillMarketOrders) {
            position -= quantity;
        }
        return record("SELL_MKT", quantity, 0);
    }

    @Override
    public long buyLimit(String symbol, long quantity, long limitPriceCents) {
        return record("BUY_LMT", quantity, limitPriceCents);
    }

    @Override
    public long sellLimit(String symbol, long quantity, long limitPriceCents) {
        return record("SELL_LMT", quantity, limitPriceCents);
    }

    @Override
    public void cancel(String symbol, long orderId) {
        cancels.add(orderId);
    }

    @Override
    public long position(String symbol) {
        return position;
    }

    @Override
    public long cashCents() {
        return 0;
    }
}
