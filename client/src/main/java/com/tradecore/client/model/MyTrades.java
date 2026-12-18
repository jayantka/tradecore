package com.tradecore.client.model;

import com.tradecore.common.model.Side;
import java.util.ArrayList;
import java.util.List;

/** The trader's own fills since signing in, newest first, for the "My trades" tab. */
public final class MyTrades {

    /** One fill of one of the trader's orders. */
    public record Fill(long timeMillis, String symbol, Side side, long quantity, long priceCents) {

        public long valueCents() {
            return quantity * priceCents;
        }
    }

    private final List<Fill> fills = new ArrayList<>();

    public void add(Fill fill) {
        fills.add(0, fill);
    }

    /** Newest first. */
    public List<Fill> rows() {
        return List.copyOf(fills);
    }

    public int size() {
        return fills.size();
    }
}
