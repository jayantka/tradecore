package com.tradecore.bots.ml;

import com.tradecore.bots.Fill;
import com.tradecore.bots.MarketTick;
import com.tradecore.bots.OrderSink;
import com.tradecore.bots.TradingStrategy;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import weka.classifiers.functions.LinearRegression;
import weka.core.Attribute;
import weka.core.DenseInstance;
import weka.core.Instance;
import weka.core.Instances;
import weka.core.SelectedTag;

/**
 * Machine-learning bot (owner: Pranav). A Weka {@link LinearRegression} learns
 * to predict the next price move from recent returns, momentum and volatility
 * ({@link PriceFeatures}), retraining on a sliding window as new prices arrive.
 *
 * <p>Trading rule, long or flat only: if the predicted next return beats a
 * fraction of recent volatility, hold {@code quantity} shares; if it is that
 * far negative, sell back to flat. In between, keep the current position.
 *
 * <p><b>Sampling.</b> The bot takes one price sample every
 * {@code ticksPerSample} ticks. In a backtest each tick is a daily bar, so it
 * samples every tick. Live quotes arrive four times a second but the last
 * trade price can sit still for minutes, so the live bot ({@link #forLiveQuotes})
 * samples once a second and uses the mid price between best bid and best ask,
 * which moves whenever the order book does.
 */
public final class RegressionBot implements TradingStrategy {

    private static final Logger LOG = LoggerFactory.getLogger(RegressionBot.class);

    private final String symbol;
    private final long quantity;
    private final PriceFeatures features;
    private final int trainingSize;
    private final int retrainEvery;
    private final double entryVolatilityFraction;
    private final int cooldownTicks;
    private final int ticksPerSample;

    private final List<Long> prices = new ArrayList<>();
    private final Instances schema;
    private LinearRegression model;
    private int samplesSinceTraining;
    private int ticksSinceOrder;
    private long ticks;
    private double lastPrediction;

    /**
     * @param quantity                shares to hold when the model is bullish
     * @param window                  look-back for momentum and volatility features
     * @param trainingSize            most recent samples the model is trained on
     * @param retrainEvery            new samples between retrains
     * @param entryVolatilityFraction act only when |prediction| exceeds this fraction of recent volatility
     * @param cooldownTicks           ticks to wait after an order before sending another
     * @param ticksPerSample          ticks per price sample (1 = every tick)
     */
    public RegressionBot(String symbol, long quantity, int window, int trainingSize, int retrainEvery,
            double entryVolatilityFraction, int cooldownTicks, int ticksPerSample) {
        if (quantity <= 0 || trainingSize < 20 || retrainEvery <= 0 || cooldownTicks < 0
                || entryVolatilityFraction < 0 || ticksPerSample <= 0) {
            throw new IllegalArgumentException("bad RegressionBot settings");
        }
        this.symbol = symbol;
        this.quantity = quantity;
        this.features = new PriceFeatures(window);
        this.trainingSize = trainingSize;
        this.retrainEvery = retrainEvery;
        this.entryVolatilityFraction = entryVolatilityFraction;
        this.cooldownTicks = cooldownTicks;
        this.ticksPerSample = ticksPerSample;
        this.schema = emptyDataset();
        this.ticksSinceOrder = cooldownTicks;
    }

    /** Samples every tick; for backtests on daily bars. */
    public RegressionBot(String symbol, long quantity, int window, int trainingSize, int retrainEvery,
            double entryVolatilityFraction, int cooldownTicks) {
        this(symbol, quantity, window, trainingSize, retrainEvery, entryVolatilityFraction, cooldownTicks, 1);
    }

    /** Backtest defaults: 10-bar window, train on the last 200 bars, retrain every 20. */
    public RegressionBot(String symbol, long quantity) {
        this(symbol, quantity, 10, 200, 20, 0.15, 4);
    }

    /**
     * Live defaults for quotes every 250 ms: one sample a second, a 5-sample
     * window, trains after about 30 seconds, retrains every 10 seconds, and
     * waits 2 seconds after an order before sending another.
     */
    public static RegressionBot forLiveQuotes(String symbol, long quantity) {
        return new RegressionBot(symbol, quantity, 5, 120, 10, 0.15, 8, 4);
    }

    @Override
    public String name() {
        return "Weka regression";
    }

    @Override
    public String symbol() {
        return symbol;
    }

    @Override
    public void onTick(MarketTick tick, OrderSink orders) {
        ticksSinceOrder++;
        if (++ticks % ticksPerSample != 0) {
            return;
        }
        long price = samplePrice(tick);
        if (price <= 0) {
            return;
        }
        addPrice(price);
        if (model == null || samplesSinceTraining >= retrainEvery) {
            train();
        }
        if (model == null) {
            return; // still collecting data
        }

        double[] now = features.at(prices, prices.size() - 1);
        lastPrediction = predict(now);
        double volatility = now[PriceFeatures.NAMES.indexOf("volatility")];
        double threshold = entryVolatilityFraction * volatility;

        long position = orders.position(symbol);
        if (ticksSinceOrder < cooldownTicks) {
            return; // let the last order fill before acting again
        }
        if (lastPrediction > threshold && position < quantity) {
            orders.buyMarket(symbol, quantity - position);
            ticksSinceOrder = 0;
        } else if (lastPrediction < -threshold && position > 0) {
            orders.sellMarket(symbol, position);
            ticksSinceOrder = 0;
        }
    }

    @Override
    public void onFill(Fill fill, OrderSink orders) {
        LOG.debug("{} filled {} {} @ {}", name(), fill.side(), fill.quantity(), fill.priceCents());
    }

    /** The model's latest predicted next return (0 before it is trained). */
    public double lastPrediction() {
        return lastPrediction;
    }

    public boolean isTrained() {
        return model != null;
    }

    /** Mid price when the book has both sides, otherwise the last trade price. */
    static long samplePrice(MarketTick tick) {
        if (tick.bidCents() > 0 && tick.askCents() > tick.bidCents()) {
            return Math.round((tick.bidCents() + tick.askCents()) / 2.0);
        }
        return tick.lastCents();
    }

    // ---- model ----

    private void addPrice(long price) {
        prices.add(price);
        samplesSinceTraining++;
        // Keep only what the next training run can use.
        int keep = trainingSize + features.firstUsableIndex() + 1;
        if (prices.size() > keep) {
            prices.subList(0, prices.size() - keep).clear();
        }
    }

    /** Fits the regression on every (features at t, return from t to t+1) pair we have. */
    private void train() {
        int first = features.firstUsableIndex();
        int last = prices.size() - 2; // the newest price has no "next" yet
        if (last - first + 1 < 20) {
            return;
        }
        Instances data = new Instances(schema, last - first + 1);
        for (int t = first; t <= last; t++) {
            data.add(row(features.at(prices, t), PriceFeatures.nextReturn(prices, t)));
        }
        try {
            LinearRegression regression = new LinearRegression();
            regression.setAttributeSelectionMethod(
                    new SelectedTag(LinearRegression.SELECTION_NONE, LinearRegression.TAGS_SELECTION));
            regression.buildClassifier(data);
            model = regression;
            samplesSinceTraining = 0;
        } catch (Exception e) {
            // Weka declares a checked Exception; keep the previous model if training fails.
            LOG.warn("{} on {}: training failed, keeping the previous model", name(), symbol, e);
        }
    }

    private double predict(double[] x) {
        try {
            Instances one = new Instances(schema, 1);
            Instance instance = row(x, 0);
            one.add(instance);
            return model.classifyInstance(one.instance(0));
        } catch (Exception e) {
            LOG.warn("{} on {}: prediction failed", name(), symbol, e);
            return 0;
        }
    }

    private Instance row(double[] x, double target) {
        double[] values = new double[x.length + 1];
        System.arraycopy(x, 0, values, 0, x.length);
        values[x.length] = target;
        return new DenseInstance(1.0, values);
    }

    /** Numeric attributes for each feature, plus the "nextReturn" class attribute last. */
    private static Instances emptyDataset() {
        ArrayList<Attribute> attributes = new ArrayList<>();
        PriceFeatures.NAMES.forEach(name -> attributes.add(new Attribute(name)));
        attributes.add(new Attribute("nextReturn"));
        Instances data = new Instances("prices", attributes, 0);
        data.setClassIndex(data.numAttributes() - 1);
        return data;
    }
}
