package com.tradecore.bots.backtest;

import com.tradecore.common.model.Side;

/**
 * What trading costs in a backtest. Without costs, a strategy that makes a
 * few cents a trade looks profitable when it would lose money for real.
 *
 * @param basisPointsPerSide spread and slippage, in hundredths of a percent of
 *                           the price, paid on every buy and every sell
 * @param commissionCentsPerFill a flat fee per fill
 */
public record TradingCosts(double basisPointsPerSide, long commissionCentsPerFill) {

    public static final TradingCosts NONE = new TradingCosts(0, 0);

    public TradingCosts {
        if (basisPointsPerSide < 0 || commissionCentsPerFill < 0) {
            throw new IllegalArgumentException("costs cannot be negative");
        }
    }

    /** 5 basis points each way plus $1 a fill: a rough stand-in for a retail broker. */
    public static TradingCosts typical() {
        return new TradingCosts(5, 100);
    }

    /**
     * The per-share price actually paid (buy) or received (sell) once costs are
     * included. The commission is spread over the fill's shares, rounded up.
     */
    public long effectivePriceCents(Side side, long quotedCents, long quantity) {
        long slippage = Math.round(quotedCents * basisPointsPerSide / 10_000.0);
        long commission = commissionCentsPerFill == 0 ? 0 : Math.ceilDiv(commissionCentsPerFill, quantity);
        return side == Side.BUY ? quotedCents + slippage + commission
                : Math.max(1, quotedCents - slippage - commission);
    }
}
