package com.tradecore.client.ui;

import com.tradecore.bots.live.BotStats;
import com.tradecore.client.model.MarketState;
import com.tradecore.client.model.MyOrders;
import com.tradecore.client.model.MyTrades;
import com.tradecore.common.accounting.Portfolio;
import com.tradecore.common.model.CompanyNames;
import com.tradecore.common.model.Quote;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.Timer;

/**
 * The whole trading screen: symbol bar, order book, chart, order ticket, time
 * and sales, positions and open orders. Reads the models on {@link #refresh()};
 * call it only on the Swing thread.
 */
public final class TradingDesk extends JPanel {

    /** How a status message should look. */
    public enum Tone { INFO, GOOD, BAD }

    private final MarketState market;
    private final Portfolio portfolio;
    private final MyOrders orders;
    private final MyTrades myTrades;
    private final String traderId;

    private final JComboBox<String> symbolBox;
    private final JLabel lastPrice = new JLabel("-");
    private final JLabel change = new JLabel(" ");
    private final JLabel bidAsk = new JLabel(" ");
    private final JLabel volume = new JLabel(" ");
    private final JLabel status = new JLabel("Ready");
    private final JLabel connection = new JLabel(" ");

    private final OrderBookPanel book;
    private final PriceChartPanel chart = new PriceChartPanel(MarketState.CANDLE_MILLIS);
    private final OrderEntryPanel ticket;
    private final TradeTapePanel tape = new TradeTapePanel();
    private final PositionsPanel positions = new PositionsPanel();
    private final OpenOrdersPanel openOrders;
    private final BotsPanel botsPanel = new BotsPanel();
    private final MyTradesPanel myTradesPanel = new MyTradesPanel();
    private final JPanel warmUp = new JPanel(new BorderLayout(12, 0));
    private final Supplier<List<BotStats>> bots;
    private final JTabbedPane bottomTabs = new JTabbedPane();

    public TradingDesk(List<String> symbols, String traderId, MarketState market, Portfolio portfolio,
            MyOrders orders, MyTrades myTrades, OrderActions orderActions, LongConsumer onCancel,
            Supplier<List<BotStats>> bots) {
        super(new GridBagLayout());
        this.market = market;
        this.portfolio = portfolio;
        this.orders = orders;
        this.myTrades = myTrades;
        this.traderId = traderId;
        this.bots = bots;
        setBackground(Theme.APP_BG);
        setBorder(BorderFactory.createEmptyBorder(10, 10, 6, 10));

        symbolBox = new JComboBox<>(symbols.toArray(String[]::new));
        symbolBox.setFont(symbolBox.getFont().deriveFont(Font.BOLD, 15f));
        symbolBox.setMaximumRowCount(20);
        symbolBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected,
                    boolean focused) {
                // "AAPL · Apple": the ticker alone means little to a new trader.
                return super.getListCellRendererComponent(list, CompanyNames.label((String) value), index,
                        selected, focused);
            }
        });
        symbolBox.addActionListener(e -> refresh());
        ticket = new OrderEntryPanel(orderActions);
        book = new OrderBookPanel(ticket::setLimitPrice);
        openOrders = new OpenOrdersPanel(onCancel);

        GridBagConstraints c = new GridBagConstraints();
        c.fill = GridBagConstraints.BOTH;
        c.insets = new Insets(0, 0, 8, 8);

        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 3;
        c.insets = new Insets(0, 0, 8, 0);
        add(warmUpNotice(), c);

        c.gridy = 1;
        add(symbolBar(), c);

        c.gridy = 2;
        c.gridwidth = 1;
        c.weighty = 1;
        c.insets = new Insets(0, 0, 8, 8);
        book.setPreferredSize(new Dimension(300, 320));
        add(book, c);

        c.gridx = 1;
        c.weightx = 1;
        chart.setPreferredSize(new Dimension(600, 320));
        add(chart, c);

        c.gridx = 2;
        c.weightx = 0;
        c.insets = new Insets(0, 0, 8, 0);
        JPanel right = new JPanel(new BorderLayout(0, 8));
        right.setOpaque(false);
        right.add(ticket, BorderLayout.NORTH);
        right.add(tape, BorderLayout.CENTER);
        right.setPreferredSize(new Dimension(290, 320));
        add(right, c);

        c.gridx = 0;
        c.gridy = 3;
        c.gridwidth = 3;
        c.weighty = 0;
        c.insets = new Insets(0, 0, 6, 0);
        JPanel bottom = new JPanel(new BorderLayout());
        Theme.card(bottom);
        bottomTabs.addTab("Positions", null, positions, "What you own: cash, shares and profit or loss");
        bottomTabs.addTab("Open orders", null, openOrders, "Your orders that are still waiting to fill");
        bottomTabs.addTab("My trades", null, myTradesPanel, "Every fill of your orders since you signed in");
        bottomTabs.addTab("Bots", null, botsPanel, "The trading bots in this market, ranked by profit");
        bottom.add(bottomTabs, BorderLayout.CENTER);
        bottom.setPreferredSize(new Dimension(800, 230));
        add(bottom, c);

        c.gridy = 4;
        c.insets = new Insets(0, 2, 0, 2);
        add(statusBar(), c);
        refresh();
    }

    /** Whether the order ticket confirms each order first, and who to tell when the trader changes it. */
    public void setConfirmOrders(boolean on, Consumer<Boolean> onChange) {
        ticket.setConfirmOrders(on, onChange);
    }

    public String selectedSymbol() {
        return (String) symbolBox.getSelectedItem();
    }

    public void selectTab(int index) {
        bottomTabs.setSelectedIndex(index);
    }

    public void selectSymbol(String symbol) {
        symbolBox.setSelectedItem(symbol);
    }

    public void setConnection(String text) {
        connection.setText(text);
    }

    public void showStatus(String message, Tone tone) {
        status.setText(message);
        status.setForeground(switch (tone) {
            case INFO -> Theme.TEXT;
            case GOOD -> Theme.MINE;
            case BAD -> Theme.DOWN;
        });
    }

    /** Redraws everything from the models. */
    public void refresh() {
        String symbol = selectedSymbol();
        long last = market.lastPriceCents(symbol);
        long open = market.openPriceCents(symbol);
        Quote quote = market.quote(symbol);

        lastPrice.setText(Formats.price(last));
        long delta = last - open;
        change.setText(open == 0 ? " " : Formats.signedMoney(delta) + "  " + Formats.percent(delta, open));
        Color tone = Theme.forSign(delta);
        change.setForeground(tone);
        lastPrice.setForeground(tone == Theme.TEXT ? Theme.TEXT : tone);
        if (quote != null) {
            bidAsk.setText("Bid " + Formats.price(quote.bestBidCents()) + "   Ask " + Formats.price(quote.bestAskCents()));
            volume.setText("Volume " + Formats.quantity(quote.volume()));
        }

        book.show(market.book(symbol));
        chart.show(symbol, market.candles(symbol), last, MarketState.CANDLE_MILLIS);
        ticket.setSymbol(symbol);
        ticket.setReferencePrice(last);
        tape.show(market.tape(symbol), traderId);
        positions.show(portfolio);
        List<MyOrders.Row> rows = orders.rows();
        openOrders.show(rows);
        bottomTabs.setTitleAt(1, rows.isEmpty() ? "Open orders" : "Open orders (" + rows.size() + ")");
        List<MyTrades.Fill> fills = myTrades.rows();
        myTradesPanel.show(fills);
        bottomTabs.setTitleAt(2, fills.isEmpty() ? "My trades" : "My trades (" + fills.size() + ")");
        List<BotStats> leaderboard = bots.get();
        botsPanel.show(leaderboard);
        bottomTabs.setTitleAt(3, leaderboard.isEmpty() ? "Bots" : "Bots (" + leaderboard.size() + ")");
    }

    private JPanel symbolBar() {
        JPanel bar = new JPanel(new BorderLayout());
        Theme.card(bar);
        JPanel leftSide = new JPanel(new FlowLayout(FlowLayout.LEFT, 18, 0));
        leftSide.setOpaque(false);
        lastPrice.setFont(Theme.mono(24f).deriveFont(Font.BOLD));
        change.setFont(Theme.mono(14f));
        for (JLabel label : List.of(bidAsk, volume)) {
            label.setForeground(Theme.MUTED);
            label.setFont(Theme.mono(13f));
        }
        symbolBox.setToolTipText("The stock you are looking at and trading: its ticker symbol and company");
        lastPrice.setToolTipText("Last price: what the most recent trade was done at");
        change.setToolTipText("Change since this session opened");
        bidAsk.setToolTipText("<html><b>Bid</b>: the most a buyer will pay right now.<br>"
                + "<b>Ask</b>: the least a seller will accept right now.</html>");
        volume.setToolTipText("Shares traded this session");
        leftSide.add(symbolBox);
        leftSide.add(lastPrice);
        leftSide.add(change);
        leftSide.add(bidAsk);
        leftSide.add(volume);
        bar.add(leftSide, BorderLayout.WEST);

        JLabel user = new JLabel(traderId);
        user.setForeground(Theme.MUTED);
        bar.add(user, BorderLayout.EAST);
        return bar;
    }

    /**
     * The notice shown when the desk opens: the bots need a little while to
     * start trading, so a flat chart at first is expected, not a fault. It
     * goes away by itself once the market is busy (see {@link #marketWarmedUp}),
     * after a minute, or when closed.
     */
    private JPanel warmUpNotice() {
        warmUp.setBackground(new Color(0x1C2B3A));
        warmUp.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 3, 0, 0, new Color(0x58A6FF)),
                BorderFactory.createEmptyBorder(8, 12, 8, 8)));
        JLabel text = new JLabel("<html><b>The market is warming up.</b> The trading bots take up to about 30 "
                + "seconds to get going, so prices and the chart may hardly move at first. Your orders work "
                + "straight away.</html>");
        text.setForeground(Theme.TEXT);
        JButton close = new JButton("Got it");
        close.putClientProperty("FlatLaf.style", "focusWidth: 0");
        close.addActionListener(e -> marketWarmedUp());
        warmUp.add(text, BorderLayout.CENTER);
        warmUp.add(close, BorderLayout.EAST);
        Timer timeout = new Timer(60_000, e -> marketWarmedUp());
        timeout.setRepeats(false);
        timeout.start();
        return warmUp;
    }

    /** Hides the warm-up notice; called once trades are flowing. */
    public void marketWarmedUp() {
        if (warmUp.isVisible()) {
            warmUp.setVisible(false);
            revalidate();
        }
    }

    private JPanel statusBar() {
        JPanel bar = new JPanel(new BorderLayout());
        bar.setOpaque(false);
        connection.setForeground(Theme.MUTED);
        bar.add(status, BorderLayout.WEST);
        bar.add(connection, BorderLayout.EAST);
        return bar;
    }
}
