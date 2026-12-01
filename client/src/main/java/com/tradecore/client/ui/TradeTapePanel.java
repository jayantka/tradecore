package com.tradecore.client.ui;

import com.tradecore.common.model.Trade;
import java.awt.BorderLayout;
import java.awt.Component;
import java.util.List;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;

/** Recent trades for the selected symbol, newest first. Up-ticks green, down-ticks red, yours gold. */
final class TradeTapePanel extends JPanel {

    private static final int MAX_ROWS = 60;
    private final ListTableModel<Trade> model = new ListTableModel<>(TradeTapePanel::cell, "Time", "Price", "Size");
    private String traderId = "";

    TradeTapePanel() {
        super(new BorderLayout(0, 8));
        Theme.card(this);
        add(Theme.title("Time & sales"), BorderLayout.NORTH);

        JTable table = new JTable(model);
        Theme.table(table);
        table.setRowSelectionAllowed(false);
        table.setFocusable(false);
        table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus,
                    int row, int column) {
                super.getTableCellRendererComponent(t, value, false, false, row, column);
                setFont(Theme.mono(12f));
                setHorizontalAlignment(column == 0 ? SwingConstants.LEFT : SwingConstants.RIGHT);
                Trade trade = model.rowAt(row);
                boolean mine = traderId.equals(trade.buyerId()) || traderId.equals(trade.sellerId());
                if (mine) {
                    setForeground(Theme.MINE);
                } else if (column == 1 && row + 1 < model.getRowCount()) {
                    long previous = model.rowAt(row + 1).priceCents();
                    setForeground(trade.priceCents() >= previous ? Theme.UP : Theme.DOWN);
                } else {
                    setForeground(column == 0 ? Theme.MUTED : Theme.TEXT);
                }
                return this;
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        add(scroll, BorderLayout.CENTER);
    }

    void show(List<Trade> newestFirst, String traderId) {
        this.traderId = traderId == null ? "" : traderId;
        model.setRows(newestFirst.subList(0, Math.min(MAX_ROWS, newestFirst.size())));
    }

    private static Object cell(Trade t, int column) {
        return switch (column) {
            case 0 -> Formats.time(t.timestampMillis());
            case 1 -> Formats.price(t.priceCents());
            default -> Formats.quantity(t.quantity());
        };
    }
}
