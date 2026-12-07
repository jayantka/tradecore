package com.tradecore.server.risk;

import com.tradecore.common.exception.MarketClosedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Whether the exchange takes new orders. The operator opens and closes the
 * market from the server console; cancels are always allowed.
 */
public final class MarketHours {

    private static final Logger LOG = LoggerFactory.getLogger(MarketHours.class);

    private volatile boolean open;

    public MarketHours(boolean open) {
        this.open = open;
    }

    public boolean isOpen() {
        return open;
    }

    public void open() {
        open = true;
        LOG.info("Market OPEN");
    }

    public void close() {
        open = false;
        LOG.info("Market CLOSED: new orders are refused until it reopens");
    }

    public void checkOpen() throws MarketClosedException {
        if (!open) {
            throw new MarketClosedException("market is closed");
        }
    }
}
