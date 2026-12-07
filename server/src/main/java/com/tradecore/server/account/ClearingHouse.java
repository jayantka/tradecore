package com.tradecore.server.account;

import com.tradecore.common.exception.InsufficientFundsException;
import com.tradecore.common.model.Trade;
import com.tradecore.server.db.SettlementService;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Settles every trade the engine produces: first the live balances (under the
 * account locks, so the next risk check already sees them), then the database
 * on the settlement thread.
 */
public final class ClearingHouse {

    private static final Logger LOG = LoggerFactory.getLogger(ClearingHouse.class);

    private final AccountBook accounts;
    private final SettlementService settlement;

    public ClearingHouse(AccountBook accounts, SettlementService settlement) {
        this.accounts = accounts;
        this.settlement = settlement;
    }

    /**
     * Applies the trade to the live balances and queues it for the database.
     *
     * @throws InsufficientFundsException if either side could not cover it; the
     *         trade is then neither applied nor stored
     */
    public CompletableFuture<Void> clear(Trade trade) throws InsufficientFundsException {
        try {
            accounts.applyTrade(trade);
        } catch (InsufficientFundsException e) {
            LOG.error("Trade {} could not settle: {}", trade.tradeId(), e.getMessage());
            throw e;
        }
        return settlement.settle(trade);
    }
}
