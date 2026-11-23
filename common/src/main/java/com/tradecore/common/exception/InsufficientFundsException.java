package com.tradecore.common.exception;

/** The trader lacks the cash or shares this order needs. */
public class InsufficientFundsException extends TradeCoreException {

    private static final long serialVersionUID = 1L;

    public InsufficientFundsException(String message) {
        super(message);
    }
}
