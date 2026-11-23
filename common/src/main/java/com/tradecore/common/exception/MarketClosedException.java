package com.tradecore.common.exception;

/** Orders are not accepted because the market is closed. */
public class MarketClosedException extends TradeCoreException {

    private static final long serialVersionUID = 1L;

    public MarketClosedException(String message) {
        super(message);
    }
}
