package com.tradecore.client.gateway;

import com.tradecore.common.marketdata.BookListener;
import com.tradecore.common.marketdata.QuoteListener;
import com.tradecore.common.marketdata.TradeListener;
import com.tradecore.common.model.Side;
import com.tradecore.common.protocol.OrderAck;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

/**
 * Everything the client needs from an exchange. The Swing client only talks to
 * this interface, so the simulated market and the real socket connection are
 * interchangeable.
 *
 * <p>Listeners are called on gateway threads, never on the Swing event thread.
 */
public interface ExchangeGateway extends AutoCloseable {

    /** Connects and logs in. Returns the trader id the exchange assigned. */
    String connect(String username, char[] password) throws IOException;

    /** Symbols listed on the exchange, in display order. */
    List<String> symbols();

    /** Sends a limit order; returns its order id. The result arrives as an {@link OrderAck}. */
    long placeLimitOrder(String symbol, Side side, long quantity, long limitPriceCents);

    /** Sends a market order; returns its order id. The result arrives as an {@link OrderAck}. */
    long placeMarketOrder(String symbol, Side side, long quantity);

    /** Asks to cancel the unfilled part of an order. The result arrives as an {@link OrderAck}. */
    void cancelOrder(String symbol, long orderId);

    void addTradeListener(TradeListener listener);

    void addQuoteListener(QuoteListener listener);

    void addBookListener(BookListener listener);

    void addOrderAckListener(Consumer<OrderAck> listener);

    /** Short description for the status bar, for example "Simulated market". */
    String description();

    @Override
    void close();
}
