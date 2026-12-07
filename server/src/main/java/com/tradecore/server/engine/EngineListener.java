package com.tradecore.server.engine;

import com.tradecore.common.marketdata.BookListener;
import com.tradecore.common.marketdata.QuoteListener;
import com.tradecore.common.marketdata.TradeListener;
import com.tradecore.common.model.Order;

/**
 * What the matching engine tells the server. Trades, quotes and books use the
 * shared observer interfaces; the order lifecycle callbacks let the server
 * release held funds and answer cancels. May be called from any engine thread.
 */
public interface EngineListener extends TradeListener, QuoteListener, BookListener {

    /** Why an order left the engine for good. */
    enum CloseReason {
        /** Fully filled. */
        FILLED,
        /** Cancelled at the trader's request. */
        CANCELLED,
        /** A market order's remainder found no liquidity and was dropped. */
        EXPIRED
    }

    /** The order will not trade again. Called after its last trade, if any. */
    void onOrderClosed(Order order, CloseReason reason);

    /** A cancel could not be done, for example because the order already filled. */
    void onCancelRejected(String traderId, long orderId, String reason);
}
