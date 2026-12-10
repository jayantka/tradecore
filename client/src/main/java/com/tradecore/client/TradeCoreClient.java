package com.tradecore.client;

import com.formdev.flatlaf.FlatDarkLaf;
import com.tradecore.bots.live.BotRunner;
import com.tradecore.client.gateway.SimulatedMarket;
import com.tradecore.client.ui.LoginDialog;
import com.tradecore.client.ui.MainFrame;
import com.tradecore.client.ui.TradingDesk;
import com.tradecore.common.gateway.ExchangeGateway;
import com.tradecore.common.gateway.SocketExchangeGateway;
import java.io.IOException;
import javax.swing.JOptionPane;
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
 * (port 9090 by default). It opens a sign-in window for the server, username
 * and password, filled in from the options given; with both {@code --user} and
 * {@code --password} it signs in without the window. A new username is
 * registered with its password on first sign-in. The demo bots each log in
 * with their own name and {@code --bot-password}.
 */
public final class TradeCoreClient {

    private static final Logger LOG = LoggerFactory.getLogger(TradeCoreClient.class);
    private static final long STARTING_CASH_CENTS = 100_000_00L;
    private static final String DEFAULT_BOT_PASSWORD = "tradecore-bots";

    private TradeCoreClient() {
    }

    public static void main(String[] args) throws Exception {
        String server = option(args, "--server", null);
        FlatDarkLaf.setup();
        if (server == null) {
            runSimulated(args, option(args, "--user", "trader1"));
        } else {
            runOnExchange(args, server);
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

    private static void runOnExchange(String[] args, String server) throws Exception {
        String user = option(args, "--user", null);
        String given = option(args, "--password", null);
        char[] botPassword = option(args, "--bot-password", DEFAULT_BOT_PASSWORD).toCharArray();
        ExchangeApp app = new ExchangeApp(hasFlag(args, "--no-bots"), botPassword);

        if (user != null && given != null) {
            // Both on the command line (scripts, quick demos): sign in without the window.
            LoginDialog.Address address;
            try {
                address = LoginDialog.Address.parse(server);
            } catch (IllegalArgumentException e) {
                showConnectError(new IOException("bad --server " + server + ": " + e.getMessage()));
                return;
            }
            SocketExchangeGateway gateway = new SocketExchangeGateway(address.host(), address.port());
            String traderId;
            try {
                traderId = gateway.connect(user, given.toCharArray());
            } catch (IOException e) {
                gateway.close();
                showConnectError(e);
                return;
            }
            LoginDialog.Session session = new LoginDialog.Session(gateway, traderId, address.host(), address.port());
            SwingUtilities.invokeLater(() -> app.open(session));
        } else {
            SwingUtilities.invokeLater(() -> app.signIn(server, user));
        }
    }

    /**
     * One run of the client on the exchange: a desk per signed-in user, and the
     * demo bots, which start with the first session and keep trading while
     * users sign out and in. All methods run on the event thread.
     */
    private static final class ExchangeApp {

        private final boolean noBots;
        private final char[] botPassword;
        private BotRunner bots;

        ExchangeApp(boolean noBots, char[] botPassword) {
            this.noBots = noBots;
            this.botPassword = botPassword;
        }

        /** Shows the sign-in window; exits the app if the user cancels. */
        void signIn(String server, String user) {
            LoginDialog.Session session = LoginDialog.show(server, user);
            if (session == null) {
                LOG.info("Sign-in cancelled");
                exit();
                return;
            }
            open(session);
        }

        /** Opens the trading desk for a signed-in user. */
        void open(LoginDialog.Session session) {
            SocketExchangeGateway gateway = session.gateway();
            // Start the desk from the exchange's balances, so positions and equity match the account.
            long cash = gateway.login().cashCents();
            LOG.info("Signed in as {} ({}), cash {} cents, holdings {}", session.traderId(), gateway.description(),
                    cash, gateway.login().shares());
            startBots(session.host(), session.port());
            BotRunner running = bots;
            DeskController controller = new DeskController(gateway, cash, gateway.login().shares(),
                    running::leaderboard);
            TradingDesk desk = controller.createDesk(session.traderId());
            MainFrame[] frame = new MainFrame[1];
            Runnable signOut = () -> {
                frame[0].dispose();
                controller.shutdown(); // closes this user's connection
                LOG.info("Signed out {}", session.traderId());
                signIn(session.host() + ":" + session.port(), null);
            };
            Runnable exit = () -> {
                controller.shutdown();
                exit();
            };
            frame[0] = new MainFrame(desk, gateway.symbols(), session.traderId(), signOut, exit);
            frame[0].setVisible(true);
        }

        private void startBots(String host, int port) {
            if (bots != null) {
                return;
            }
            bots = noBots ? new BotRunner()
                    : BotRunner.demoFleet(() -> new SocketExchangeGateway(host, port, botPassword));
            try {
                bots.startAll();
            } catch (IOException e) {
                LOG.warn("Demo bots not started: {}", e.getMessage());
            }
        }

        private void exit() {
            if (bots != null) {
                bots.stopAll();
            }
            System.exit(0);
        }
    }

    private static void showDesk(DeskController controller, String traderId, ExchangeGateway gateway,
            Runnable shutdown) {
        SwingUtilities.invokeLater(() -> {
            TradingDesk desk = controller.createDesk(traderId);
            Runnable exit = () -> {
                shutdown.run();
                System.exit(0);
            };
            new MainFrame(desk, gateway.symbols(), traderId, null, exit).setVisible(true);
        });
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
