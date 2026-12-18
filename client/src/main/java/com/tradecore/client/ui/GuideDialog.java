package com.tradecore.client.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Window;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.text.html.HTMLEditorKit;

/**
 * The getting-started guide: a list of short topics on the left (a
 * {@link JList}) and the selected topic on the right. It opens by itself the
 * first time a trader signs in, and any time from Help, or with F1.
 *
 * <p>Back and Next step through the topics in order, so a first-time trader can
 * simply read it front to back; the glossary at the end explains every term
 * on the screen.
 */
public final class GuideDialog extends JDialog {

    /** One page of the guide. */
    record Topic(String title, String html) {
    }

    static final List<Topic> TOPICS = List.of(
            new Topic("Welcome", """
                    <h1>Welcome to TradeCore</h1>
                    <p>TradeCore is a <b>practice stock exchange</b>. Everyone connected, people and trading
                    bots, buys and sells from each other in real time. The money is not real, so experiment
                    freely.</p>
                    <p>A new account starts with practice cash (by default <b>$100,000</b>) and
                    <b>1,000 shares of every stock</b> listed, so you can buy or sell straight away. With
                    many stocks listed, those shares are worth millions, so do not be surprised by a large
                    account value: what matters is how it changes.</p>
                    <p>When you first sign in, the market may look quiet for up to half a minute while the
                    trading bots start up. That is normal.</p>
                    <h2>Your first trade in four steps</h2>
                    <ol>
                    <li>Pick a stock in the box at the top left, for example <b>AAPL</b>.</li>
                    <li>Look at the <b>order book</b> on the left: green rows are people wanting to buy,
                    red rows are people wanting to sell.</li>
                    <li>In the <b>order ticket</b> on the right, choose <b>Market</b>, a quantity such as 10,
                    and press <b>Buy</b>.</li>
                    <li>Watch the status bar at the bottom: it says when your order fills. Your new shares
                    appear in <b>Positions</b>.</li>
                    </ol>
                    <p>Press <b>Next</b> to learn what each part of the screen does.</p>
                    """),
            new Topic("The screen", """
                    <h1>What you are looking at</h1>
                    <ul>
                    <li><b>Top bar</b>: the stock you are viewing and its company, its last trade price, how much it moved
                    since the session opened, the best bid and ask, and how many shares traded.</li>
                    <li><b>Order book</b> (left): every price people are waiting to buy or sell at.</li>
                    <li><b>Chart</b> (middle): the price over time. Each bar (a <i>candle</i>) covers 5
                    seconds.</li>
                    <li><b>Order ticket</b> (right): where you buy and sell.</li>
                    <li><b>Time &amp; sales</b> (right): every trade as it happens. Your own trades are
                    highlighted in gold.</li>
                    <li><b>Positions / Open orders / My trades / Bots</b> (bottom): what you own, your orders
                    that are still waiting, every trade you made, and how the trading bots are doing.</li>
                    </ul>
                    <p>Hover over any part of the screen for a short explanation.</p>
                    """),
            new Topic("Buying and selling", """
                    <h1>Placing an order</h1>
                    <p>An <b>order</b> is an instruction to buy or sell a number of shares. In the order
                    ticket:</p>
                    <ol>
                    <li>Choose the order <b>type</b>: <b>Limit</b> or <b>Market</b> (next page).</li>
                    <li>Enter the <b>quantity</b>: how many shares.</li>
                    <li>For a limit order, enter your <b>limit price</b>. Clicking a row in the order book
                    copies its price into the ticket.</li>
                    <li>Read the sentence under the boxes: it says in plain words what will happen.</li>
                    <li>Press <b>Buy</b> or <b>Sell</b>. You are asked to confirm (you can turn that off in
                    the ticket).</li>
                    </ol>
                    <p>Before an order is accepted the exchange checks that you can pay for it: a buy needs
                    enough cash, a sell needs enough shares. That money or those shares are <i>held</i>
                    until the order fills or you cancel it.</p>
                    """),
            new Topic("Limit or market?", """
                    <h1>Limit orders and market orders</h1>
                    <h2>Market order: trade now</h2>
                    <p>Buys at the cheapest price anyone is selling at, or sells at the highest price anyone
                    is paying, right away. You get speed, but you do not choose the price. If there is
                    nobody to trade with, the order is cancelled.</p>
                    <h2>Limit order: name your price</h2>
                    <p>A limit <b>buy</b> at $100 means "buy at $100 <i>or less</i>". A limit <b>sell</b> at
                    $100 means "sell at $100 <i>or more</i>". If nobody matches your price yet, the order
                    <b>waits in the order book</b> (see the Open orders tab) until someone does, or until
                    you cancel it.</p>
                    <h2>Which should I use?</h2>
                    <p>Starting out, a limit order at or near the current price is the safer choice: you
                    never pay more than you meant to.</p>
                    <p>To protect traders from mistakes, limit prices must stay within 20% of the last
                    trade price.</p>
                    """),
            new Topic("The order book", """
                    <h1>Reading the order book</h1>
                    <p>The order book lists every limit order waiting to trade, grouped by price.</p>
                    <ul>
                    <li><b>Bids</b> (green) are buyers. The top bid is the most anyone will pay right now.</li>
                    <li><b>Asks</b> (red) are sellers. The top ask is the least anyone will sell for.</li>
                    <li>The <b>spread</b> is the gap between the best ask and the best bid. A small spread
                    means the stock is easy to trade.</li>
                    <li>The size column is how many shares are waiting at that price.</li>
                    </ul>
                    <p>A trade happens when a buyer's price meets a seller's. If several orders wait at the
                    same price, the one that arrived <b>first</b> trades first: this is called
                    <i>price-time priority</i>.</p>
                    """),
            new Topic("Your money", """
                    <h1>Positions and profit</h1>
                    <ul>
                    <li><b>Cash</b>: money you can spend.</li>
                    <li><b>Account value</b>: everything you own at the latest prices, cash plus shares.</li>
                    <li><b>Value at sign-in</b>: what it was all worth when you signed in.</li>
                    <li><b>Change since sign-in</b>: the difference. It moves even if you do nothing, because
                    the prices of the shares you hold move.</li>
                    <li><b>Avg cost</b>: the average price you paid per share.</li>
                    <li><b>On shares held</b> (unrealized P&amp;L): profit or loss on shares you still own, if you
                    sold them at the last price. It changes as the price moves.</li>
                    <li><b>From trades closed</b> (realized P&amp;L): profit or loss you locked in by selling.</li>
                    </ul>
                    <p>The <b>My trades</b> tab lists every trade you made since signing in, with the price you
                    got.</p>
                    <p>Green means a gain and red a loss. P&amp;L stands for "profit and loss".</p>
                    """),
            new Topic("Orders that wait", """
                    <h1>Open orders and cancelling</h1>
                    <p>A limit order that does not fill right away appears in the <b>Open orders</b> tab,
                    with how much of it has filled so far.</p>
                    <p>To cancel one, select it and press <b>Cancel selected</b>. Whatever had not filled is
                    cancelled, and the cash or shares it was holding become available again.</p>
                    <p>Your open orders stay on the exchange when you sign out, as on a real exchange, so
                    they can still fill while you are away.</p>
                    """),
            new Topic("The bots", """
                    <h1>Who are you trading with?</h1>
                    <p>Besides other people, trading bots keep the market busy:</p>
                    <ul>
                    <li><b>Market makers</b> (mm-...) always offer to buy a little below and sell a little
                    above the price, so there is someone to trade with.</li>
                    <li><b>Noise traders</b> (noise-...) trade at random, like everyday investors.</li>
                    <li><b>Trend followers</b> (trend-...) buy when the short-term average price rises above
                    the long-term one, and sell when it falls below.</li>
                    <li>The <b>ML bot</b> (ml-aapl) learns from recent prices with linear regression and
                    trades on its prediction.</li>
                    </ul>
                    <p>The Bots tab ranks them by profit. Can you beat them?</p>
                    """),
            new Topic("Glossary", """
                    <h1>Glossary</h1>
                    <dl>
                    <dt><b>Account value (equity)</b></dt><dd>Cash plus the value of your shares at the last
                    price.</dd>
                    <dt><b>Ask</b></dt><dd>The lowest price a seller will accept right now.</dd>
                    <dt><b>Bid</b></dt><dd>The highest price a buyer will pay right now.</dd>
                    <dt><b>Candle</b></dt><dd>One bar of the chart: the open, high, low and close price over a
                    few seconds. Green if the price rose, red if it fell.</dd>
                    <dt><b>Fill</b></dt><dd>When your order trades, fully or partly.</dd>
                    <dt><b>Hold</b></dt><dd>Cash or shares set aside for an order that has not filled yet.</dd>
                    <dt><b>Last price</b></dt><dd>The price of the most recent trade.</dd>
                    <dt><b>Limit order</b></dt><dd>Buy at or below, or sell at or above, a price you set.</dd>
                    <dt><b>Market order</b></dt><dd>Buy or sell immediately at the best price available.</dd>
                    <dt><b>Order book</b></dt><dd>All waiting limit orders for a stock, by price.</dd>
                    <dt><b>P&amp;L</b></dt><dd>Profit and loss.</dd>
                    <dt><b>Position</b></dt><dd>How many shares of a stock you own.</dd>
                    <dt><b>Spread</b></dt><dd>Best ask minus best bid.</dd>
                    <dt><b>Ticker</b></dt><dd>A stock's short code, such as AAPL for Apple. The company name
                    appears next to it.</dd>
                    <dt><b>Volume</b></dt><dd>How many shares have traded this session.</dd>
                    </dl>
                    """));

    private static final String CSS = "body { font-family: SansSerif; font-size: 13pt; color: #D1D4DC; margin: 4px 10px; }"
            + "h1 { font-size: 19pt; color: #FFFFFF; margin-top: 0; margin-bottom: 8px; }"
            + "h2 { font-size: 14pt; color: #26A69A; margin-top: 12px; margin-bottom: 4px; }"
            + "p { margin-top: 0; margin-bottom: 9px; } li { margin-bottom: 5px; }"
            + "dt { margin-top: 7px; } dd { margin-left: 14px; color: #B2B8C6; }"
            + "b { color: #FFFFFF; } i { color: #F5B942; }";

    private final JList<String> topics = new JList<>(TOPICS.stream().map(Topic::title).toArray(String[]::new));
    private final JEditorPane page = new JEditorPane();
    private final JButton back = new JButton("← Back");
    private final JButton next = new JButton("Next →");
    private final JLabel progress = new JLabel();

    /**
     * @param showAtSignIn whether the "show at sign-in" box starts ticked
     * @param onShowAtSignInChanged told when the trader ticks or unticks it
     */
    public GuideDialog(Window owner, boolean showAtSignIn, Consumer<Boolean> onShowAtSignInChanged) {
        super(owner, "Getting started with TradeCore", ModalityType.MODELESS);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        JPanel root = new JPanel(new BorderLayout(14, 0));
        root.setBackground(Theme.APP_BG);
        root.setBorder(BorderFactory.createEmptyBorder(16, 16, 12, 16));

        topics.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        topics.setBackground(Theme.CARD);
        topics.setFixedCellHeight(34);
        topics.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(JList<?> list, Object value, int index,
                    boolean selected, boolean focused) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, false);
                label.setText((index + 1) + ".  " + value);
                label.setBorder(BorderFactory.createEmptyBorder(0, 12, 0, 12));
                label.setFont(label.getFont().deriveFont(selected ? Font.BOLD : Font.PLAIN, 13f));
                label.setForeground(selected ? Color.WHITE : Theme.TEXT);
                label.setBackground(selected ? new Color(0x2A2E39) : Theme.CARD);
                return label;
            }
        });
        topics.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                showTopic(topics.getSelectedIndex());
            }
        });
        JScrollPane list = new JScrollPane(topics);
        list.setPreferredSize(new Dimension(210, 0));
        list.setBorder(BorderFactory.createLineBorder(Theme.CARD_BORDER));
        root.add(list, BorderLayout.WEST);

        HTMLEditorKit kit = new HTMLEditorKit();
        kit.getStyleSheet().addRule(CSS);
        page.setEditorKit(kit);
        page.setEditable(false);
        page.setBackground(Theme.CARD);
        page.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        JScrollPane content = new JScrollPane(page);
        content.setBorder(BorderFactory.createLineBorder(Theme.CARD_BORDER));
        root.add(content, BorderLayout.CENTER);

        JCheckBox showAgain = new JCheckBox("Show this guide when I sign in", showAtSignIn);
        showAgain.setOpaque(false);
        showAgain.setForeground(Theme.MUTED);
        showAgain.addActionListener(e -> onShowAtSignInChanged.accept(showAgain.isSelected()));
        progress.setForeground(Theme.MUTED);
        back.addActionListener(e -> topics.setSelectedIndex(topics.getSelectedIndex() - 1));
        next.addActionListener(e -> {
            int at = topics.getSelectedIndex();
            if (at == TOPICS.size() - 1) {
                dispose();
            } else {
                topics.setSelectedIndex(at + 1);
            }
        });
        next.putClientProperty("FlatLaf.style", "background: #26A69A; foreground: #FFFFFF; borderWidth: 0;"
                + " hoverBackground: #2BB8AB; focusWidth: 0");

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));
        bottom.add(showAgain, BorderLayout.WEST);
        JPanel steps = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        steps.setOpaque(false);
        steps.add(progress);
        steps.add(back);
        steps.add(next);
        bottom.add(steps, BorderLayout.EAST);
        root.add(bottom, BorderLayout.SOUTH);

        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        setContentPane(root);
        setSize(900, 620);
        setLocationRelativeTo(owner);
        topics.setSelectedIndex(0);
    }

    /** Opens the guide at the topic with this title (the glossary, say). */
    public void showTopic(String title) {
        for (int i = 0; i < TOPICS.size(); i++) {
            if (TOPICS.get(i).title().equals(title)) {
                topics.setSelectedIndex(i);
                return;
            }
        }
    }

    private void showTopic(int index) {
        if (index < 0) {
            return;
        }
        page.setText("<html><body>" + TOPICS.get(index).html() + "</body></html>");
        page.setCaretPosition(0);
        back.setEnabled(index > 0);
        next.setText(index == TOPICS.size() - 1 ? "Start trading" : "Next →");
        progress.setText((index + 1) + " of " + TOPICS.size());
    }
}
