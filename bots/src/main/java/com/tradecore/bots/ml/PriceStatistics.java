package com.tradecore.bots.ml;

import java.util.List;

/**
 * Descriptive statistics over price series, as in the Java ML lecture:
 * mean, sample variance and standard deviation, plus simple returns.
 */
public final class PriceStatistics {

    private PriceStatistics() {
    }

    public static double mean(double[] values) {
        if (values.length == 0) {
            throw new IllegalArgumentException("mean of no values");
        }
        double sum = 0;
        for (double value : values) {
            sum += value;
        }
        return sum / values.length;
    }

    /** Sample variance (divides by n - 1); 0 for fewer than two values. */
    public static double variance(double[] values) {
        if (values.length < 2) {
            return 0;
        }
        double mean = mean(values);
        double squares = 0;
        for (double value : values) {
            squares += (value - mean) * (value - mean);
        }
        return squares / (values.length - 1);
    }

    public static double standardDeviation(double[] values) {
        return Math.sqrt(variance(values));
    }

    /** Simple returns between consecutive prices: {@code p[i] / p[i-1] - 1}. */
    public static double[] returns(List<Long> pricesCents) {
        double[] returns = new double[Math.max(0, pricesCents.size() - 1)];
        for (int i = 1; i < pricesCents.size(); i++) {
            returns[i - 1] = (double) pricesCents.get(i) / pricesCents.get(i - 1) - 1;
        }
        return returns;
    }
}
