package com.tradecore.client.ui;

import com.tradecore.common.model.BookLevel;
import com.tradecore.common.model.BookSnapshot;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.function.LongConsumer;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

/** Bid and ask depth side by side, with size bars. Clicking a price copies it into the order ticket. */
final class OrderBookPanel extends JPanel {

    private final BookModel model = new BookModel();
    private final JLabel spread = new JLabel(" ");

    OrderBookPanel(LongConsumer onPriceClicked) {
        super(new BorderLayout(0, 8));
        Theme.card(this);

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(Theme.title("Order book"), BorderLayout.WEST);
        spread.setForeground(Theme.MUTED);
        header.add(spread, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        JTable table = new JTable(model);
        Theme.table(table);
        table.setRowSelectionAllowed(false);
        table.setFocusable(false);
        table.setDefaultRenderer(Object.class, new DepthRenderer());
        table.setToolTipText("Click a price to use it in the order ticket");
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = table.rowAtPoint(e.getPoint());
                int column = table.columnAtPoint(e.getPoint());
                long price = model.priceAt(row, column);
                if (price > 0) {
                    onPriceClicked.accept(price);
                }
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(null);
        add(scroll, BorderLayout.CENTER);
    }

    void show(BookSnapshot book) {
        model.setBook(book);
        if (book == null || book.bids().isEmpty() || book.asks().isEmpty()) {
            spread.setText(" ");
        } else {
            spread.setText("Spread " + Formats.price(book.asks().get(0).priceCents() - book.bids().get(0).priceCents()));
        }
    }

    private static final class BookModel extends AbstractTableModel {

        private static final String[] COLUMNS = {"Bid size", "Bid", "Ask", "Ask size"};
        private List<BookLevel> bids = List.of();
        private List<BookLevel> asks = List.of();
        private long maxQuantity = 1;

        void setBook(BookSnapshot book) {
            bids = book == null ? List.of() : book.bids();
            asks = book == null ? List.of() : book.asks();
            maxQuantity = 1;
            for (BookLevel level : bids) {
                maxQuantity = Math.max(maxQuantity, level.quantity());
            }
            for (BookLevel level : asks) {
                maxQuantity = Math.max(maxQuantity, level.quantity());
            }
            fireTableDataChanged();
        }

        BookLevel level(int row, int column) {
            List<BookLevel> side = column < 2 ? bids : asks;
            return row >= 0 && row < side.size() ? side.get(row) : null;
        }

        long priceAt(int row, int column) {
            BookLevel level = column < 0 ? null : level(row, column);
            return level == null ? 0 : level.priceCents();
        }

        double fill(int row, int column) {
            BookLevel level = level(row, column);
            return level == null ? 0 : (double) level.quantity() / maxQuantity;
        }

        @Override
        public int getRowCount() {
            return Math.max(bids.size(), asks.size());
        }

        @Override
        public int getColumnCount() {
            return COLUMNS.length;
        }

        @Override
        public String getColumnName(int column) {
            return COLUMNS[column];
        }

        @Override
        public Object getValueAt(int row, int column) {
            BookLevel level = level(row, column);
            if (level == null) {
                return "";
            }
            return column == 0 || column == 3 ? Formats.quantity(level.quantity()) : Formats.price(level.priceCents());
        }
    }

    /** Paints a size bar behind each cell: bids grow from the middle leftward, asks rightward. */
    private final class DepthRenderer extends DefaultTableCellRenderer {

        private double fill;
        private boolean bid;

        DepthRenderer() {
            setOpaque(false);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus,
                int row, int column) {
            super.getTableCellRendererComponent(table, value, false, false, row, column);
            bid = column < 2;
            fill = model.fill(row, column);
            setHorizontalAlignment(column == 0 ? SwingConstants.LEFT : column == 3 ? SwingConstants.RIGHT
                    : SwingConstants.CENTER);
            setFont(Theme.mono(12.5f));
            setForeground(column == 1 ? Theme.UP : column == 2 ? Theme.DOWN : Theme.TEXT);
            return this;
        }

        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(Theme.CARD);
            g.fillRect(0, 0, getWidth(), getHeight());
            // Each side's two columns share one bar, so draw relative to the pair.
            int pairWidth = getWidth() * 2;
            int bar = (int) Math.round(pairWidth * fill);
            g.setColor(bid ? Theme.UP_BAR : Theme.DOWN_BAR);
            if (bid) {
                int offsetInPair = getX() % pairWidth;
                g.fillRect(pairWidth - bar - offsetInPair, 1, bar, getHeight() - 2);
            } else {
                int offsetInPair = (getX() - pairWidth) % pairWidth;
                g.fillRect(-offsetInPair, 1, bar, getHeight() - 2);
            }
            super.paintComponent(g);
        }
    }
}
