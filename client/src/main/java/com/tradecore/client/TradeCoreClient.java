package com.tradecore.client;

import com.formdev.flatlaf.FlatDarkLaf;
import com.tradecore.bots.live.BotRunner;
import com.tradecore.client.gateway.SimulatedMarket;
import com.tradecore.client.prefs.ClientSettings;
import com.tradecore.client.prefs.KnownServers;
import com.tradecore.client.ui.LoginDialog;
import com.tradecore.client.ui.MainFrame;
import com.tradecore.client.ui.TradingDesk;
import com.tradecore.common.gateway.ExchangeGateway;
import com.tradecore.common.gateway.SocketExchangeGateway;
import java.io.IOException;
import java.util.List;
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
 * (port 9090 by default). It opens a sign-in window (with a Create account
 * mode for new traders), filled in from the options given or, if the trader
 * chose "Remember me", from last time; with both {@code --user} and
 * {@code --password} it signs in without the window. The demo bots each log in
 * with their own name and {@code --bot-password}.
 *
 * <p>The first time a trader signs in, the getting-started guide opens.
 */
public final class TradeCoreClient {

    private static final Logger LOG = LoggerFactory.getLogger(TradeCoreClient.class);
    private static final long STARTING_CASH_CENTS = 100_000_00L;
    private static final String DEFAULT_BOT_PASSWORD = "tradecore-bots";

    private TradeCoreClient() {
    }

    public static void main(String[] args) throws Exception {
        String server = option(args, "--server", null);
        ClientSettings settings = ClientSettings.load();
        FlatDarkLaf.setup();
        if (server == null) {
            runSimulated(args, option(args, "--user", "trader1"), settings);
        } else {
            runOnExchange(args, server, settings);
        }
    }

    private static void runSimulated(String[] args, String user, ClientSettings settings) throws IOException {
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
        showDesk(controller, traderId, gateway, settings, () -> {
            bots.stopAll();
            controller.shutdown();
            simulatedMarket.shutdown();
        });
    }

    private static void runOnExchange(String[] args, String server, ClientSettings settings) throws Exception {
        String user = option(args, "--user", null);
        String given = option(args, "--password", null);
        char[] botPassword = option(args, "--bot-password", DEFAULT_BOT_PASSWORD).toCharArray();
        ExchangeApp app = new ExchangeApp(hasFlag(args, "--no-bots"), botPassword, settings);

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
        private final ClientSettings settings;
        private final KnownServers knownServers = KnownServers.load();
        private BotRunner bots;

        ExchangeApp(boolean noBots, char[] botPassword, ClientSettings settings) {
            this.noBots = noBots;
            this.botPassword = botPassword;
            this.settings = settings;
        }

        /**
         * Shows the sign-in window; exits the app if the user cancels.
         *
         * @param server the server to fill in, or null for the remembered one
         */
        void signIn(String server, String user) {
            LoginDialog.Session session = LoginDialog.show(settings, knownServers, server, user);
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
            startBots(session.host(), session.port(), gateway.symbols());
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
            frame[0] = new MainFrame(desk, gateway.symbols(), session.traderId(), signOut, exit, settings);
            welcome(frame[0], desk, session.traderId(), session.newAccount(), settings);
        }

        private void startBots(String host, int port, List<String> symbols) {
            if (bots != null) {
                return;
            }
            bots = noBots ? new BotRunner()
                    : BotRunner.demoFleet(symbols, () -> new SocketExchangeGateway(host, port, botPassword));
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
            ClientSettings settings, Runnable shutdown) {
        SwingUtilities.invokeLater(() -> {
            TradingDesk desk = controller.createDesk(traderId);
            Runnable exit = () -> {
                shutdown.run();
                System.exit(0);
            };
            MainFrame frame = new MainFrame(desk, gateway.symbols(), traderId, null, exit, settings);
            welcome(frame, desk, traderId, false, settings);
        });
    }

    /**
     * Shows the desk; the first time this trader signs in on this computer (or
     * right after creating the account), opens the getting-started guide too.
     */
    private static void welcome(MainFrame frame, TradingDesk desk, String traderId, boolean newAccount,
            ClientSettings settings) {
        desk.setConfirmOrders(settings.confirmOrders(), settings::setConfirmOrders);
        frame.setVisible(true);
        if (newAccount || settings.showGuideAtSignIn(traderId)) {
            settings.setShowGuideAtSignIn(traderId, false); // once, unless the trader ticks "show at sign-in"
            desk.showStatus(newAccount ? "Welcome, " + traderId + "! Your account is ready. Press F1 for the guide."
                    : "Welcome, " + traderId + ". Press F1 for the guide at any time.", TradingDesk.Tone.GOOD);
            frame.openGuide("Welcome");
        }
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
