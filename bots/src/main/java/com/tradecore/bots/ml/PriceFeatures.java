package com.tradecore.bots.ml;

import java.util.List;

/**
 * Turns a price history into the numbers the regression learns from. For the
 * price at index {@code t} it uses only prices up to {@code t}, never later
 * ones, so the model cannot peek at the future.
 *
 * <ol>
 *   <li>{@code ret1}, {@code ret2}, {@code ret3}: the last three one-step returns</li>
 *   <li>{@code momentum}: how far the price is above its moving average</li>
 *   <li>{@code volatility}: standard deviation of the recent returns</li>
 * </ol>
 */
public final class PriceFeatures {

    /** Feature names, in the order {@link #at} returns them. */
    public static final List<String> NAMES = List.of("ret1", "ret2", "ret3", "momentum", "volatility");

    private final int window;

    /** @param window prices in the moving average and returns in the volatility (at least 3) */
    public PriceFeatures(int window) {
        if (window < 3) {
            throw new IllegalArgumentException("window must be at least 3, got " + window);
        }
        this.window = window;
    }

    /** The smallest index {@link #at} accepts: it needs {@code window} returns before it. */
    public int firstUsableIndex() {
        return window;
    }

    /** Features for the price at index {@code t}. */
    public double[] at(List<Long> prices, int t) {
        if (t < window || t >= prices.size()) {
            throw new IllegalArgumentException("need " + window + " earlier prices for index " + t);
        }
        List<Long> recent = prices.subList(t - window, t + 1); // window + 1 prices -> window returns
        double[] returns = PriceStatistics.returns(recent);
        int n = returns.length;

        double[] closes = new double[window];
        for (int i = 0; i < window; i++) {
            closes[i] = recent.get(i + 1);
        }
        double movingAverage = PriceStatistics.mean(closes);

        return new double[] {
            returns[n - 1],
            returns[n - 2],
            returns[n - 3],
            prices.get(t) / movingAverage - 1,
            PriceStatistics.standardDeviation(returns)
        };
    }

    /** The return from index {@code t} to {@code t + 1}: what the model learns to predict. */
    public static double nextReturn(List<Long> prices, int t) {
        return (double) prices.get(t + 1) / prices.get(t) - 1;
    }
}
