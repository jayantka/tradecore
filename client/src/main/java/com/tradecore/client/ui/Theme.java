package com.tradecore.client.ui;

import java.awt.Color;
import java.awt.Font;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.table.DefaultTableCellRenderer;

/** Colors, fonts and table styling shared by every panel. */
public final class Theme {

    public static final Color UP = new Color(0x26A69A);
    public static final Color DOWN = new Color(0xEF5350);
    public static final Color UP_BAR = new Color(38, 166, 154, 45);
    public static final Color DOWN_BAR = new Color(239, 83, 80, 45);
    public static final Color MUTED = new Color(0x8B94A7);
    public static final Color MINE = new Color(0xF5B942);
    public static final Color CARD = new Color(0x1E222D);
    public static final Color CARD_BORDER = new Color(0x2A2E39);
    public static final Color APP_BG = new Color(0x131722);
    public static final Color GRID = new Color(0x2A2E39);
    public static final Color TEXT = new Color(0xD1D4DC);

    private Theme() {
    }

    public static Color forSign(long value) {
        return value > 0 ? UP : value < 0 ? DOWN : TEXT;
    }

    public static JLabel title(String text) {
        JLabel label = new JLabel(text.toUpperCase());
        label.setForeground(MUTED);
        label.setFont(label.getFont().deriveFont(Font.BOLD, 11f));
        return label;
    }

    /** A dark rounded card around a section. */
    public static void card(JComponent component) {
        component.setBackground(CARD);
        component.setOpaque(true);
        Border line = BorderFactory.createLineBorder(CARD_BORDER, 1, true);
        component.setBorder(BorderFactory.createCompoundBorder(line, BorderFactory.createEmptyBorder(8, 10, 8, 10)));
    }

    public static void table(JTable table) {
        table.setRowHeight(22);
        table.setShowGrid(false);
        table.setFillsViewportHeight(true);
        table.setBackground(CARD);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setResizingAllowed(false);
        table.setSelectionBackground(UIManager.getColor("Table.selectionBackground"));
    }

    /** Right-aligns the given columns, which hold numbers. */
    public static void rightAlign(JTable table, int... columns) {
        DefaultTableCellRenderer right = new DefaultTableCellRenderer();
        right.setHorizontalAlignment(SwingConstants.RIGHT);
        for (int column : columns) {
            table.getColumnModel().getColumn(column).setCellRenderer(right);
        }
    }

    /** Fixed-width font so columns of prices line up. */
    public static Font mono(float size) {
        return new Font(Font.MONOSPACED, Font.PLAIN, Math.round(size)).deriveFont(size);
    }
}
