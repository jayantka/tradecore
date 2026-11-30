package com.tradecore.client.ui;

import com.tradecore.common.model.Prices;
import com.tradecore.common.model.Side;
import java.awt.Color;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/** Order ticket: type, quantity, price, and Buy / Sell buttons. */
final class OrderEntryPanel extends JPanel {

    private final JLabel symbolLabel = new JLabel(" ");
    private final JComboBox<String> type = new JComboBox<>(new String[] {"Limit", "Market"});
    private final JSpinner quantity = new JSpinner(new SpinnerNumberModel(100, 1, 1_000_000, 10));
    private final JTextField price = new JTextField(8);
    private final JLabel estimate = new JLabel(" ");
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
        actions.submitOrder(side, isMarket(), qty, limit);
    }

    private void updateFields() {
        price.setEnabled(!isMarket());
        updateEstimate();
    }

    private void updateEstimate() {
        long qty = ((Number) quantity.getValue()).longValue();
        long unit = referencePriceCents;
        if (!isMarket()) {
            try {
                unit = Prices.parse(price.getText());
            } catch (RuntimeException e) {
                unit = 0;
            }
        }
        estimate.setText(unit > 0 ? "Est. value " + Formats.money(qty * unit) : " ");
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
