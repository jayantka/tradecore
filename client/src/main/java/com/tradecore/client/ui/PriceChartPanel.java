package com.tradecore.client.ui;

import com.tradecore.client.model.CandleSeries.Candle;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Font;
import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.JPanel;
import org.jfree.chart.ChartPanel;
import org.jfree.chart.JFreeChart;
import org.jfree.chart.axis.AxisLocation;
import org.jfree.chart.axis.DateAxis;
import org.jfree.chart.axis.NumberAxis;
import org.jfree.chart.plot.ValueMarker;
import org.jfree.chart.plot.XYPlot;
import org.jfree.chart.renderer.xy.CandlestickRenderer;
import org.jfree.chart.ui.RectangleAnchor;
import org.jfree.chart.ui.RectangleInsets;
import org.jfree.chart.ui.TextAnchor;
import org.jfree.data.xy.DefaultOHLCDataset;
import org.jfree.data.xy.OHLCDataItem;

/** Live candlestick chart for the selected symbol, with a last-price line. */
final class PriceChartPanel extends JPanel {

    private final XYPlot plot;
    private final JLabel title = Theme.title("Price");

    PriceChartPanel(long candleMillis) {
        super(new BorderLayout(0, 6));
        Theme.card(this);

        DateAxis timeAxis = new DateAxis();
        timeAxis.setDateFormatOverride(new SimpleDateFormat("HH:mm:ss"));
        NumberAxis priceAxis = new NumberAxis();
        priceAxis.setAutoRangeIncludesZero(false);
        priceAxis.setNumberFormatOverride(new DecimalFormat("0.00"));
        for (var axis : List.of(timeAxis, priceAxis)) {
            axis.setTickLabelPaint(Theme.MUTED);
            axis.setAxisLinePaint(Theme.GRID);
            axis.setTickMarkPaint(Theme.GRID);
            axis.setTickLabelFont(Theme.mono(11f));
        }

        CandlestickRenderer renderer = new CandlestickRenderer();
        renderer.setUpPaint(Theme.UP);
        renderer.setDownPaint(Theme.DOWN);
        renderer.setSeriesPaint(0, Theme.MUTED);
        renderer.setUseOutlinePaint(false);
        renderer.setDrawVolume(false);
        renderer.setAutoWidthMethod(CandlestickRenderer.WIDTHMETHOD_SMALLEST);
        renderer.setMaxCandleWidthInMilliseconds(candleMillis * 0.7);

        plot = new XYPlot(null, timeAxis, priceAxis, renderer);
        plot.setBackgroundPaint(Theme.CARD);
        plot.setOutlineVisible(false);
        plot.setDomainGridlinePaint(Theme.GRID);
        plot.setRangeGridlinePaint(Theme.GRID);
        plot.setDomainGridlineStroke(new BasicStroke(1f));
        plot.setRangeGridlineStroke(new BasicStroke(1f));
        plot.setRangeAxisLocation(AxisLocation.BOTTOM_OR_RIGHT);
        plot.setAxisOffset(RectangleInsets.ZERO_INSETS);

        JFreeChart chart = new JFreeChart(null, JFreeChart.DEFAULT_TITLE_FONT, plot, false);
        chart.setBackgroundPaint(Theme.CARD);
        chart.setPadding(RectangleInsets.ZERO_INSETS);

        ChartPanel chartPanel = new ChartPanel(chart, false, false, false, false, false);
        chartPanel.setDomainZoomable(false);
        chartPanel.setRangeZoomable(false);
        chartPanel.setMinimumDrawWidth(0);
        chartPanel.setMinimumDrawHeight(0);
        chartPanel.setMaximumDrawWidth(4000);
        chartPanel.setMaximumDrawHeight(3000);
        chartPanel.setBackground(Theme.CARD);

        add(title, BorderLayout.NORTH);
        add(chartPanel, BorderLayout.CENTER);
    }

    void show(String symbol, List<Candle> candles, long lastPriceCents, long candleMillis) {
        title.setText((symbol + "  ·  " + candleMillis / 1000 + "s candles").toUpperCase());
        OHLCDataItem[] items = candles.stream()
                .map(c -> new OHLCDataItem(new Date(c.startMillis()), c.open() / 100.0, c.high() / 100.0,
                        c.low() / 100.0, c.close() / 100.0, c.volume()))
                .toArray(OHLCDataItem[]::new);
        plot.setDataset(new DefaultOHLCDataset(symbol, items));

        plot.clearRangeMarkers();
        if (lastPriceCents > 0 && !candles.isEmpty()) {
            Candle last = candles.get(candles.size() - 1);
            ValueMarker marker = new ValueMarker(lastPriceCents / 100.0);
            marker.setPaint(last.close() >= last.open() ? Theme.UP : Theme.DOWN);
            marker.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                    new float[] {4f, 4f}, 0f));
            marker.setLabel(Formats.price(lastPriceCents));
            marker.setLabelFont(Theme.mono(11f).deriveFont(Font.BOLD));
            marker.setLabelPaint(Theme.TEXT);
            marker.setLabelAnchor(RectangleAnchor.TOP_LEFT);
            marker.setLabelTextAnchor(TextAnchor.BOTTOM_LEFT);
            plot.addRangeMarker(marker);
        }
    }
}
