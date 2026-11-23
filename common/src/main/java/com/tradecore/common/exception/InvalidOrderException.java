package com.tradecore.common.exception;

/** The order is malformed (bad symbol, price, quantity or signature). */
public class InvalidOrderException extends TradeCoreException {

    private static final long serialVersionUID = 1L;

    public InvalidOrderException(String message) {
        super(message);
    }
}
