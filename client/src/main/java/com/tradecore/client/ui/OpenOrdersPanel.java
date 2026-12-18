package com.tradecore.client.ui;

import com.tradecore.client.model.MyOrders;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.List;
import java.util.function.LongConsumer;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;

/** The trader's working orders, with a Cancel button. Keeps the selection across refreshes. */
final class OpenOrdersPanel extends JPanel {

    private final ListTableModel<MyOrders.Row> model = new ListTableModel<>(OpenOrdersPanel::cell,
            "Order", "Symbol", "Side", "Type", "Quantity", "Filled", "Price", "Status");
    private final JTable table = new JTable(model);
    private final JLabel empty = new JLabel("No orders waiting. A limit order that doesn't fill right away waits "
            + "here until it fills or you cancel it.");

    OpenOrdersPanel(LongConsumer onCancel) {
        super(new BorderLayout(0, 6));
        setOpaque(false);
        Theme.table(table);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        Theme.rightAlign(table, 0, 4, 5, 6);

        JButton cancel = new JButton("Cancel selected");
        cancel.setToolTipText("Cancel the selected order; whatever has not filled yet is cancelled");
        cancel.addActionListener(e -> {
            int row = table.getSelectedRow();
            if (row >= 0) {
                onCancel.accept(model.rowAt(row).orderId());
            }
        });
        empty.setForeground(Theme.MUTED);
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        bar.setOpaque(false);
        bar.add(cancel);
        bar.add(javax.swing.Box.createHorizontalStrut(12));
        bar.add(empty);

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        add(scroll, BorderLayout.CENTER);
        add(bar, BorderLayout.SOUTH);
    }

    void show(List<MyOrders.Row> rows) {
        long selectedId = table.getSelectedRow() >= 0 ? model.rowAt(table.getSelectedRow()).orderId() : -1;
        model.setRows(rows);
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).orderId() == selectedId) {
                table.setRowSelectionInterval(i, i);
            }
        }
        empty.setVisible(rows.isEmpty());
    }

    private static Object cell(MyOrders.Row r, int column) {
        return switch (column) {
            case 0 -> r.orderId();
            case 1 -> r.symbol();
            case 2 -> r.side();
            case 3 -> r.market() ? "Market" : "Limit";
            case 4 -> Formats.quantity(r.quantity());
            case 5 -> Formats.quantity(r.filled());
            case 6 -> r.market() ? "MKT" : Formats.price(r.priceCents());
            default -> switch (r.status()) {
                case PENDING -> "Sending";
                case OPEN -> "Working";
                case CANCELLING -> "Cancelling";
            };
        };
    }
}
