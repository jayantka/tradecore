package com.tradecore.client.ui;

import com.tradecore.bots.live.BotStats;
import java.awt.BorderLayout;
import java.awt.Component;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;

/** Live leaderboard of the trading bots, best P&amp;L first. */
final class BotsPanel extends JPanel {

    private final ListTableModel<BotStats> model = new ListTableModel<>(BotsPanel::cell,
            "#", "Bot", "Strategy", "Symbol", "Position", "Trades", "P&L", "Equity");
    private final JLabel empty = new JLabel("No bots running");

    BotsPanel() {
        super(new BorderLayout(0, 6));
        setOpaque(false);
        JTable table = new JTable(model);
        Theme.table(table);
        Theme.rightAlign(table, 0, 4, 5, 7);
        table.getColumnModel().getColumn(0).setMaxWidth(40);
        table.getColumnModel().getColumn(0).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus,
                    int row, int column) {
                super.getTableCellRendererComponent(t, row + 1, selected, focus, row, column);
                setForeground(Theme.MUTED);
                setHorizontalAlignment(SwingConstants.RIGHT);
                return this;
            }
        });
        table.getColumnModel().getColumn(6).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus,
                    int row, int column) {
                super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                setForeground(Theme.forSign(model.rowAt(row).pnlCents()));
                setHorizontalAlignment(SwingConstants.RIGHT);
                return this;
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        empty.setForeground(Theme.MUTED);
        add(scroll, BorderLayout.CENTER);
        add(empty, BorderLayout.SOUTH);
    }

    void show(List<BotStats> leaderboard) {
        model.setRows(leaderboard);
        empty.setVisible(leaderboard.isEmpty());
    }

    private static Object cell(BotStats b, int column) {
        return switch (column) {
            case 0 -> "";
            case 1 -> b.botId();
            case 2 -> b.strategy();
            case 3 -> b.symbol();
            case 4 -> Formats.quantity(b.position());
            case 5 -> Formats.quantity(b.trades());
            case 6 -> Formats.signedMoney(b.pnlCents());
            default -> Formats.money(b.equityCents());
        };
    }
}
