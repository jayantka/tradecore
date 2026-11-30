package com.tradecore.client.ui;

import com.tradecore.common.model.Side;

/** What the order ticket asks the controller to do. */
public interface OrderActions {

    /** Places an order for the selected symbol; the price is ignored for market orders. */
    void submitOrder(Side side, boolean market, long quantity, long limitPriceCents);
}
