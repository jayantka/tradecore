package com.tradecore.client;

import java.awt.BorderLayout;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;

/** Swing client entry point (owner: Jayant). Placeholder window for now. */
public final class TradeCoreClient {

    private TradeCoreClient() {
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(TradeCoreClient::showWindow);
    }

    private static void showWindow() {
        JFrame frame = new JFrame("TradeCore");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.add(new JLabel("TradeCore client: not connected", SwingConstants.CENTER), BorderLayout.CENTER);
        frame.setSize(1000, 700);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }
}
