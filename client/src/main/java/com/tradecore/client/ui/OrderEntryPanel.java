package com.tradecore.client.ui;

import com.tradecore.common.model.Prices;
import com.tradecore.common.model.Side;
import java.awt.Color;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * Order ticket: type, quantity, price, and Buy / Sell buttons.
 *
 * <p>For first-time traders it explains itself: a sentence under the boxes
 * says in plain words what Buy and what Sell would do, every control has a
 * tooltip, and (unless turned off) each order is confirmed in a dialog that
 * spells it out before it is sent.
 */
final class OrderEntryPanel extends JPanel {

    private final JLabel symbolLabel = new JLabel(" ");
    private final JComboBox<String> type = new JComboBox<>(new String[] {"Limit", "Market"});
    private final JSpinner quantity = new JSpinner(new SpinnerNumberModel(100, 1, 1_000_000, 10));
    private final JTextField price = new JTextField(8);
    private final JLabel estimate = new JLabel(" ");
    private final JCheckBox confirm = new JCheckBox("Confirm before sending");
    private Consumer<Boolean> onConfirmChanged = on -> { };
    private final JLabel error = new JLabel(" ");
    private long referencePriceCents;

    OrderEntryPanel(OrderActions actions) {
        super(new GridBagLayout());
        Theme.card(this);
        symbolLabel.setFont(symbolLabel.getFont().deriveFont(Font.BOLD, 15f));
        estimate.setForeground(Theme.MUTED);
        error.setForeground(Theme.DOWN);
        price.setFont(Theme.mono(13f));

        JButton buy = sideButton("Buy", Theme.UP);
        JButton sell = sideButton("Sell", Theme.DOWN);
        buy.addActionListener(e -> submit(actions, Side.BUY));
        sell.addActionListener(e -> submit(actions, Side.SELL));
        buy.setToolTipText("Send an order to buy this stock");
        sell.setToolTipText("Send an order to sell this stock");
        type.setToolTipText("<html><b>Limit</b>: you choose the worst price you accept; the order may wait.<br>"
                + "<b>Market</b>: trade right now at the best price available.</html>");
        quantity.setToolTipText("How many shares to buy or sell");
        price.setToolTipText("<html>Buy: the most you will pay per share.<br>Sell: the least you will accept."
                + "<br>Tip: click a row in the order book to copy its price.</html>");
        estimate.setFont(estimate.getFont().deriveFont(12f));
        confirm.setOpaque(false);
        confirm.setForeground(Theme.MUTED);
        confirm.setFont(confirm.getFont().deriveFont(12f));
        confirm.setSelected(true);
        confirm.setToolTipText("Ask \"Send this order?\" with a plain-English summary before each order");
        confirm.addActionListener(e -> onConfirmChanged.accept(confirm.isSelected()));
        type.addActionListener(e -> updateFields());
        quantity.addChangeListener(e -> updateEstimate());
        price.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                updateEstimate();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                updateEstimate();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                updateEstimate();
            }
        });

        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 0, 3, 8);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0;
        c.gridy = 0;
        c.gridwidth = 2;
        add(Theme.title("Order ticket"), c);
        c.gridy++;
        add(symbolLabel, c);
        c.gridwidth = 1;
        row(c, "Type", type);
        row(c, "Quantity", quantity);
        row(c, "Limit price", price);

        c.gridx = 0;
        c.gridy++;
        c.gridwidth = 2;
        add(estimate, c);

        JPanel buttons = new JPanel(new GridLayout(1, 2, 8, 0));
        buttons.setOpaque(false);
        buttons.add(buy);
        buttons.add(sell);
        c.gridy++;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(8, 0, 2, 0);
        add(buttons, c);
        c.gridy++;
        c.insets = new Insets(2, 0, 0, 0);
        add(error, c);
        c.gridy++;
        c.insets = new Insets(0, 0, 0, 0);
        add(confirm, c);
        updateFields();
    }

    void setSymbol(String symbol) {
        if (!symbol.equals(symbolLabel.getText())) {
            symbolLabel.setText(symbol);
            price.setText("");
            error.setText(" ");
        }
    }

    /** Last trade price, used for the estimate and to prefill an empty price box. */
    void setReferencePrice(long cents) {
        referencePriceCents = cents;
        if (price.getText().isBlank() && cents > 0 && !isMarket()) {
            price.setText(Prices.format(cents));
        }
        updateEstimate();
    }

    void setLimitPrice(long cents) {
        type.setSelectedItem("Limit");
        price.setText(Prices.format(cents));
    }

    /** Whether orders are confirmed in a dialog first, and who to tell when the trader changes it. */
    void setConfirmOrders(boolean on, Consumer<Boolean> onChange) {
        confirm.setSelected(on);
        onConfirmChanged = onChange;
    }

    private boolean isMarket() {
        return "Market".equals(type.getSelectedItem());
    }

    private void submit(OrderActions actions, Side side) {
        long qty = ((Number) quantity.getValue()).longValue();
        long limit = 0;
        if (!isMarket()) {
            try {
                limit = Prices.parse(price.getText());
            } catch (RuntimeException e) {
                error.setText("Enter a price like 123.45");
                return;
            }
            if (limit <= 0) {
                error.setText("Price must be above zero");
                return;
            }
        }
        error.setText(" ");
        if (confirm.isSelected() && !confirmed(side, qty, limit)) {
            return;
        }
        actions.submitOrder(side, isMarket(), qty, limit);
    }

    private void updateFields() {
        price.setEnabled(!isMarket());
        updateEstimate();
    }

    private boolean confirmed(Side side, long qty, long limit) {
        String verb = side == Side.BUY ? "Buy" : "Sell";
        String text = "<html><body style='width:330px'><b>" + verb + " " + Formats.quantity(qty) + " "
                + symbolLabel.getText() + (isMarket() ? " at market" : " at " + Formats.money(limit)) + "?</b><br><br>"
                + explain(side, isMarket(), qty, limit, referencePriceCents) + "</body></html>";
        Object[] options = {verb, "Cancel"};
        int choice = JOptionPane.showOptionDialog(this, text, "Send this order?", JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        return choice == 0;
    }

    private void updateEstimate() {
        long qty = ((Number) quantity.getValue()).longValue();
        long limit = 0;
        if (!isMarket()) {
            try {
                limit = Prices.parse(price.getText());
            } catch (RuntimeException e) {
                limit = 0;
            }
            if (limit <= 0) {
                estimate.setText("<html><body style='width:185px'>Enter a limit price to see what this order "
                        + "would do.</body></html>");
                return;
            }
        } else if (referencePriceCents <= 0) {
            estimate.setText(" ");
            return;
        }
        estimate.setText("<html><body style='width:185px'>" + summary(isMarket(), qty, limit, referencePriceCents)
                + "</body></html>");
    }

    /** One short line per side, shown under the boxes as the trader types. */
    static String summary(boolean market, long qty, long limitCents, long lastCents) {
        if (market) {
            return "<b>Buy</b> or <b>sell</b> right now, for about " + Formats.money(qty * lastCents) + ".";
        }
        String total = Formats.money(qty * limitCents);
        return "<b>Buy</b> pays at most " + total + ".<br><b>Sell</b> gets at least " + total + ".";
    }

    /** What an order will do, in plain words, for the confirmation dialog. */
    static String explain(Side side, boolean market, long qty, long limitCents, long lastCents) {
        boolean buy = side == Side.BUY;
        String shares = Formats.quantity(qty) + (qty == 1 ? " share" : " shares");
        if (market) {
            return "A <b>market order</b> trades right away at the best price "
                    + (buy ? "anyone is selling at" : "anyone is paying") + ". The last trade was at "
                    + Formats.money(lastCents) + ", so expect about " + Formats.money(qty * lastCents) + " for "
                    + shares + ". If nobody is " + (buy ? "selling" : "buying") + ", the order is cancelled.";
        }
        String limit = Formats.money(limitCents);
        boolean likelyNow = lastCents > 0 && (buy ? limitCents >= lastCents : limitCents <= lastCents);
        String when = likelyNow
                ? "The last trade was at " + Formats.money(lastCents) + ", so it will probably fill right away."
                : "The last trade was at " + Formats.money(lastCents) + ", so it will probably wait in the order "
                        + "book until a " + (buy ? "seller" : "buyer") + " meets your price. You can cancel it "
                        + "from the Open orders tab.";
        return "A <b>limit order</b> " + (buy ? "buys" : "sells") + " " + shares + " at " + limit
                + (buy ? " or less" : " or more") + ". " + when + "<br><br>"
                + (buy ? "Up to " + Formats.money(qty * limitCents) + " of your cash is held"
                        : "The " + shares + (qty == 1 ? " is" : " are") + " held") + " until it fills or you cancel it.";
    }

    private void row(GridBagConstraints c, String label, JComponent field) {
        c.gridy++;
        c.gridx = 0;
        c.fill = GridBagConstraints.NONE;
        JLabel name = new JLabel(label);
        name.setForeground(Theme.MUTED);
        add(name, c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        add(field, c);
        c.weightx = 0;
    }

    private static JButton sideButton(String text, Color color) {
        JButton button = new JButton(text);
        button.setBackground(color);
        button.setForeground(Color.WHITE);
        button.setFont(button.getFont().deriveFont(Font.BOLD, 13f));
        button.setFocusPainted(false);
        return button;
    }
}
