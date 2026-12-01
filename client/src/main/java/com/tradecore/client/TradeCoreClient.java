package com.tradecore.client;

import com.formdev.flatlaf.FlatDarkLaf;
import com.tradecore.client.gateway.ExchangeGateway;
import com.tradecore.client.gateway.SimulatedExchangeGateway;
import com.tradecore.client.ui.MainFrame;
import com.tradecore.client.ui.TradingDesk;
import java.io.IOException;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Swing client entry point.
 *
 * <p>Usage: {@code TradeCoreClient [--user NAME]}. Runs against the simulated
 * market until the socket gateway to the real exchange server exists.
 */
public final class TradeCoreClient {

    private static final Logger LOG = LoggerFactory.getLogger(TradeCoreClient.class);
    private static final long STARTING_CASH_CENTS = 100_000_00L;

    private TradeCoreClient() {
    }

    public static void main(String[] args) throws Exception {
        String user = option(args, "--user", "trader1");
        FlatDarkLaf.setup();

        ExchangeGateway gateway = SimulatedExchangeGateway.withDefaultSymbols();
        DeskController controller = new DeskController(gateway, STARTING_CASH_CENTS);
        String traderId;
        try {
            traderId = gateway.connect(user, new char[0]);
        } catch (IOException e) {
            LOG.error("Could not connect", e);
            JOptionPane.showMessageDialog(null, "Could not connect: " + e.getMessage(), "TradeCore",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }
        LOG.info("Connected as {} ({})", traderId, gateway.description());

        SwingUtilities.invokeLater(() -> {
            TradingDesk desk = controller.createDesk(traderId);
            Runnable exit = () -> {
                controller.shutdown();
                System.exit(0);
            };
            new MainFrame(desk, gateway.symbols(), exit).setVisible(true);
        });
    }

    private static String option(String[] args, String name, String fallback) {
        for (int i = 0; i + 1 < args.length; i++) {
            if (args[i].equals(name)) {
                return args[i + 1];
            }
        }
        return fallback;
    }
}
