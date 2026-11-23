package com.tradecore.server;

import com.tradecore.common.protocol.Message;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Exchange server entry point (owner: Rohith). Placeholder until the socket server lands. */
public final class ExchangeServer {

    private static final Logger LOG = LoggerFactory.getLogger(ExchangeServer.class);

    private ExchangeServer() {
    }

    public static void main(String[] args) {
        LOG.info("TradeCore exchange server skeleton; will listen on port {}", Message.DEFAULT_PORT);
    }
}
