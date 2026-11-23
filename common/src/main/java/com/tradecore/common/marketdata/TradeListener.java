package com.tradecore.common.marketdata;

import com.tradecore.common.model.Trade;

/** Observer for executed trades; register with a lambda. */
@FunctionalInterface
public interface TradeListener {
    void onTrade(Trade trade);
}
