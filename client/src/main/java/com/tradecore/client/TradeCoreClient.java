package com.tradecore.client;

import com.formdev.flatlaf.FlatDarkLaf;
import com.tradecore.bots.live.BotRunner;
import com.tradecore.client.gateway.SimulatedMarket;
import com.tradecore.client.ui.MainFrame;
import com.tradecore.client.ui.TradingDesk;
import com.tradecore.common.gateway.ExchangeGateway;
import com.tradecore.common.gateway.SocketExchangeGateway;
import com.tradecore.common.protocol.Message;
import java.io.IOException;
import javax.swing.JOptionPane;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Swing client entry point.
 *
 * <p>Usage: {@code TradeCoreClient [--user NAME] [--no-bots]} runs against the
 * simulated market, with the demo bots trading in it.
 *
 * <p>{@code TradeCoreClient --server HOST[:PORT] [--user NAME] [--password PW]
 * [--bot-password PW] [--no-bots]} trades on the real exchange server instead
 * (port 9090 by default). Without {@code --password} the client asks for one;
 * a new user name is registered with that password on first login. The demo
 * bots each log in with their own name and {@code --bot-password}.
 */
public final class TradeCoreClient {

    private static final Logger LOG = LoggerFactory.getLogger(TradeCoreClient.class);
    private static final long STARTING_CASH_CENTS = 100_000_00L;
    private static final String DEFAULT_BOT_PASSWORD = "tradecore-bots";

    private TradeCoreClient() {
    }

    public static void main(String[] args) throws Exception {
        String user = option(args, "--user", "trader1");
        String server = option(args, "--server", null);
        FlatDarkLaf.setup();
        if (server == null) {
            runSimulated(args, user);
        } else {
            runOnExchange(args, user, server);
        }
    }

    private static void runSimulated(String[] args, String user) throws IOException {
        SimulatedMarket simulatedMarket = SimulatedMarket.withDefaultSymbols();
        ExchangeGateway gateway = simulatedMarket.newSession();
        BotRunner bots = hasFlag(args, "--no-bots") ? new BotRunner()
                : BotRunner.demoFleet(simulatedMarket::newSession);
        DeskController controller = new DeskController(gateway, STARTING_CASH_CENTS, bots::leaderboard);
        String traderId;
        try {
            traderId = gateway.connect(user, new char[0]);
        } catch (IOException e) {
            showConnectError(e);
            return;
        }
        LOG.info("Connected as {} ({})", traderId, gateway.description());
        bots.startAll();
        showDesk(controller, traderId, gateway, () -> {
            bots.stopAll();
            controller.shutdown();
            simulatedMarket.shutdown();
        });
    }

    private static void runOnExchange(String[] args, String user, String server) {
        int colon = server.lastIndexOf(':');
        String host = colon < 0 ? server : server.substring(0, colon);
        int port;
        try {
            port = colon < 0 ? Message.DEFAULT_PORT : Integer.parseInt(server.substring(colon + 1));
        } catch (NumberFormatException e) {
            showConnectError(new IOException("bad port in --server " + server + " (use HOST or HOST:PORT)"));
            return;
        }
        String given = option(args, "--password", null);
        char[] password = given != null ? given.toCharArray() : askPassword(user);
        if (password == null) {
            return; // cancelled
        }
        char[] botPassword = option(args, "--bot-password", DEFAULT_BOT_PASSWORD).toCharArray();

        SocketExchangeGateway gateway = new SocketExchangeGateway(host, port);
        String traderId;
        try {
            traderId = gateway.connect(user, password);
        } catch (IOException e) {
            gateway.close();
            showConnectError(e);
            return;
        }
        // Start the desk from the exchange's balances, so positions and equity match the account.
        long cash = gateway.login().cashCents();
        LOG.info("Connected as {} ({}), cash {} cents, holdings {}", traderId, gateway.description(), cash,
                gateway.login().shares());

        BotRunner bots = hasFlag(args, "--no-bots") ? new BotRunner()
                : BotRunner.demoFleet(() -> new SocketExchangeGateway(host, port, botPassword));
        DeskController controller = new DeskController(gateway, cash, gateway.login().shares(),
                bots::leaderboard);
        try {
            bots.startAll();
        } catch (IOException e) {
            LOG.warn("Demo bots not started: {}", e.getMessage());
        }
        showDesk(controller, traderId, gateway, () -> {
            bots.stopAll();
            controller.shutdown();
        });
    }

    private static void showDesk(DeskController controller, String traderId, ExchangeGateway gateway,
            Runnable shutdown) {
        SwingUtilities.invokeLater(() -> {
            TradingDesk desk = controller.createDesk(traderId);
            Runnable exit = () -> {
                shutdown.run();
                System.exit(0);
            };
            new MainFrame(desk, gateway.symbols(), exit).setVisible(true);
        });
    }

    private static char[] askPassword(String user) {
        JPasswordField field = new JPasswordField(20);
        int choice = JOptionPane.showConfirmDialog(null, field, "TradeCore password for " + user,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return choice == JOptionPane.OK_OPTION ? field.getPassword() : null;
    }

    private static void showConnectError(IOException e) {
        LOG.error("Could not connect: {}", e.getMessage());
        LOG.debug("Connect failure", e);
        JOptionPane.showMessageDialog(null, "Could not connect: " + e.getMessage(), "TradeCore",
                JOptionPane.ERROR_MESSAGE);
    }

    private static boolean hasFlag(String[] args, String flag) {
        for (String arg : args) {
            if (arg.equals(flag)) {
                return true;
            }
        }
        return false;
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
