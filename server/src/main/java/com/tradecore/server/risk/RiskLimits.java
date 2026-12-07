package com.tradecore.server.risk;

/**
 * Pre-trade limits.
 *
 * @param maxOrderQuantity    most shares in one order
 * @param maxOrderValueCents  most one order may be worth (quantity times price)
 * @param priceBandPercent    how far a limit price may be from the last trade
 *                            price (fat-finger check); also caps what a market
 *                            buy holds per share
 */
public record RiskLimits(long maxOrderQuantity, long maxOrderValueCents, int priceBandPercent) {

    public RiskLimits {
        if (maxOrderQuantity <= 0 || maxOrderValueCents <= 0 || priceBandPercent <= 0 || priceBandPercent >= 100) {
            throw new IllegalArgumentException("bad risk limits");
        }
    }

    public static RiskLimits defaults() {
        return new RiskLimits(100_000, 10_000_000_00L, 20);
    }
}
