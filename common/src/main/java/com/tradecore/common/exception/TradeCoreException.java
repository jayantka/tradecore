package com.tradecore.common.exception;

/** Base checked exception for business-rule failures the caller must handle. */
public class TradeCoreException extends Exception {

    private static final long serialVersionUID = 1L;

    public TradeCoreException(String message) {
        super(message);
    }
}
