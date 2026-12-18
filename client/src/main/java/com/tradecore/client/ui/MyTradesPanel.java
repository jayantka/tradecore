package com.tradecore.client.ui;

import com.tradecore.client.model.MyTrades;
import com.tradecore.common.model.CompanyNames;
import com.tradecore.common.model.Side;
import java.awt.BorderLayout;
import java.awt.Component;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.table.DefaultTableCellRenderer;

/** Every fill of the trader's own orders since signing in, newest first. */
final class MyTradesPanel extends JPanel {

    private final ListTableModel<MyTrades.Fill> model = new ListTableModel<>(MyTradesPanel::cell,
            "Time", "Symbol", "Company", "Side", "Quantity", "Price", "Value");
    private final JLabel empty = new JLabel("No trades yet. When one of your orders fills, it is listed here "
            + "with the price you got.");

    MyTradesPanel() {
        super(new BorderLayout(0, 6));
        setOpaque(false);
        JTable table = new JTable(model);
        Theme.table(table);
        Theme.rightAlign(table, 4, 5, 6);
        table.getColumnModel().getColumn(3).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus,
                    int row, int column) {
                super.getTableCellRendererComponent(t, value, selected, focus, row, column);
                setForeground(model.rowAt(row).side() == Side.BUY ? Theme.UP : Theme.DOWN);
                setHorizontalAlignment(SwingConstants.LEFT);
                return this;
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        add(scroll, BorderLayout.CENTER);
        empty.setForeground(Theme.MUTED);
        add(empty, BorderLayout.SOUTH);
    }

    void show(List<MyTrades.Fill> fills) {
        model.setRows(fills);
        empty.setVisible(fills.isEmpty());
    }

    private static Object cell(MyTrades.Fill f, int column) {
        return switch (column) {
            case 0 -> Formats.time(f.timeMillis());
            case 1 -> f.symbol();
            case 2 -> CompanyNames.of(f.symbol());
            case 3 -> f.side() == Side.BUY ? "Bought" : "Sold";
            case 4 -> Formats.quantity(f.quantity());
            case 5 -> Formats.price(f.priceCents());
            default -> Formats.money(f.valueCents());
        };
    }
}
