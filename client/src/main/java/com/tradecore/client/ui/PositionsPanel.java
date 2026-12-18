package com.tradecore.client.ui;

import com.tradecore.common.accounting.Portfolio;
import com.tradecore.common.accounting.PositionView;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Font;
import javax.swing.BoxLayout;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;

/** Account summary (cash, equity, P&amp;L) and one row per position. */
final class PositionsPanel extends JPanel {

    private final JLabel cash = figure();
    private final JLabel equity = figure();
    private final JLabel start = figure();
    private final JLabel total = figure();
    private final JLabel realized = figure();
    private final JLabel unrealized = figure();
    private final ListTableModel<PositionView> model = new ListTableModel<>(PositionsPanel::cell,
            "Symbol", "Quantity", "Avg cost", "Last", "Unrealized P&L", "Realized P&L");

    PositionsPanel() {
        super(new BorderLayout(0, 8));
        setOpaque(false);

        JPanel summary = new JPanel(new FlowLayout(FlowLayout.LEFT, 28, 0));
        summary.setOpaque(false);
        summary.add(stat("Cash", cash, "Money you can spend right now"));
        summary.add(stat("Account value", equity, "Cash plus all your shares at the latest prices"));
        summary.add(stat("Value at sign-in", start, "What your cash and shares were worth when you signed in"));
        summary.add(stat("Change since sign-in", total,
                "Account value minus value at sign-in: your trades plus price moves on the shares you hold"));
        summary.add(stat("From trades closed", realized, "Profit or loss locked in by selling (realized P&L)"));
        summary.add(stat("On shares held", unrealized,
                "Profit or loss on shares you still own, at the latest prices (unrealized P&L)"));
        add(summary, BorderLayout.NORTH);

        JTable table = new JTable(model);
        Theme.table(table);
        Theme.rightAlign(table, 1, 2, 3);
        DefaultTableCellRenderer pnl = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus,
                    int row, int column) {
                super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                PositionView p = model.rowAt(row);
                setForeground(Theme.forSign(column == 4 ? p.unrealizedPnlCents() : p.realizedPnlCents()));
                setHorizontalAlignment(SwingConstants.RIGHT);
                return this;
            }
        };
        table.getColumnModel().getColumn(4).setCellRenderer(pnl);
        table.getColumnModel().getColumn(5).setCellRenderer(pnl);
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        add(scroll, BorderLayout.CENTER);
    }

    void show(Portfolio portfolio) {
        cash.setText(Formats.money(portfolio.cashCents()));
        equity.setText(Formats.money(portfolio.equityCents()));
        start.setText(portfolio.fullyPriced() ? Formats.money(portfolio.startingValueCents()) : "…");
        setSigned(total, portfolio.totalPnlCents());
        setSigned(realized, portfolio.realizedPnlCents());
        setSigned(unrealized, portfolio.unrealizedPnlCents());
        model.setRows(portfolio.positions());
    }

    private static Object cell(PositionView p, int column) {
        return switch (column) {
            case 0 -> p.symbol();
            case 1 -> Formats.quantity(p.quantity());
            case 2 -> Formats.price(p.avgCostCents());
            case 3 -> Formats.price(p.markCents());
            case 4 -> Formats.signedMoney(p.unrealizedPnlCents());
            default -> Formats.signedMoney(p.realizedPnlCents());
        };
    }

    private static void setSigned(JLabel label, long cents) {
        label.setText(Formats.signedMoney(cents));
        label.setForeground(Theme.forSign(cents));
    }

    private static JLabel figure() {
        JLabel label = new JLabel("-");
        label.setFont(Theme.mono(15f).deriveFont(Font.BOLD));
        return label;
    }

    private static JPanel stat(String name, JLabel value, String tip) {
        JPanel panel = new JPanel();
        panel.setToolTipText(tip);
        value.setToolTipText(tip);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        JLabel label = new JLabel(name);
        label.setToolTipText(tip);
        label.setForeground(Theme.MUTED);
        panel.add(label);
        panel.add(value);
        return panel;
    }
}
