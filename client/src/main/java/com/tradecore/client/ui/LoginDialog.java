package com.tradecore.client.ui;

import com.tradecore.client.prefs.ClientSettings;
import com.tradecore.client.prefs.KnownServers;
import com.tradecore.common.gateway.SocketExchangeGateway;
import com.tradecore.common.protocol.LoginRequest;
import com.tradecore.common.protocol.Message;
import com.tradecore.common.security.AccountRules;
import com.tradecore.common.security.AccountRules.PasswordRule;
import com.tradecore.common.security.CredentialCipher;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * The window shown before the trading desk. It has two modes, picked with the
 * toggle at the top:
 *
 * <ul>
 *   <li><b>Sign in</b> to an existing account;</li>
 *   <li><b>Create account</b>, with a confirm-password box and a live checklist
 *       of the password rules (the same {@link AccountRules} the server
 *       enforces), so a new trader knows what is expected before pressing the button.</li>
 * </ul>
 *
 * <p>Other conveniences: a Caps Lock warning, "Remember me" for the server and
 * username (never the password), and a one-click switch when the server says
 * an account does not exist or a name is taken.
 *
 * <p>Security: the password is encrypted with the exchange's public key before
 * it is sent ({@code CredentialCipher}). The first sign-in to a server
 * remembers that key's fingerprint ({@link KnownServers}); if the key ever
 * changes, the window asks before sending the password.
 *
 * <p>Signing in runs on a {@link SwingWorker}, off the event thread, so the
 * window stays responsive.
 */
public final class LoginDialog extends JDialog {

    /** A signed-in session: the connected gateway and where it is connected to. */
    public record Session(SocketExchangeGateway gateway, String traderId, String host, int port) {

        /** True if this sign-in created the account. */
        public boolean newAccount() {
            return gateway.login() != null && gateway.login().newAccount();
        }
    }

    /** A host and port read from "HOST" or "HOST:PORT". */
    public record Address(String host, int port) {

        public static Address parse(String text) {
            String value = text.strip();
            if (value.isEmpty()) {
                throw new IllegalArgumentException("Enter the exchange server address.");
            }
            int colon = value.lastIndexOf(':');
            if (colon < 0) {
                return new Address(value, Message.DEFAULT_PORT);
            }
            String host = value.substring(0, colon).strip();
            int port;
            try {
                port = Integer.parseInt(value.substring(colon + 1).strip());
            } catch (NumberFormatException e) {
                port = -1;
            }
            if (host.isEmpty() || port < 1 || port > 65_535) {
                throw new IllegalArgumentException("Use HOST or HOST:PORT, for example localhost:9090.");
            }
            return new Address(host, port);
        }

        @Override
        public String toString() {
            return host + ":" + port;
        }
    }

    private static final Color FIELD_BG = new Color(0x2A2E39);
    private static final String DONE = "✓";
    private static final String TODO = "○";

    private final ClientSettings settings;
    private final KnownServers knownServers;

    private final JToggleButton signInTab = new JToggleButton("Sign in");
    private final JToggleButton createTab = new JToggleButton("Create account");
    private final JTextField server = new JTextField(24);
    private final JTextField username = new JTextField(24);
    private final JPasswordField password = new JPasswordField(24);
    private final JPasswordField confirm = new JPasswordField(24);
    private final JLabel confirmCaption = Theme.title("Confirm password");
    private final JLabel capsLock = new JLabel("Caps Lock is on");
    private final JPanel checklist = new JPanel(new GridLayout(0, 1, 0, 2));
    private final Map<PasswordRule, JLabel> ruleLabels = new EnumMap<>(PasswordRule.class);
    private final JLabel matchLabel = new JLabel();
    private final JCheckBox remember = new JCheckBox("Remember me on this computer");
    private final JLabel status = new JLabel(" ");
    private final JButton switchMode = new JButton();
    private final JButton submit = new JButton("Sign in");
    private final JButton cancel = new JButton("Cancel");
    private Session session;
    private SwingWorker<Session, Void> pending;

    private LoginDialog(ClientSettings settings, KnownServers knownServers, String serverAddress, String user) {
        super((java.awt.Frame) null, "TradeCore: sign in", true);
        this.settings = settings;
        this.knownServers = knownServers;
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                close();
            }

            @Override
            public void windowOpened(WindowEvent e) {
                (username.getText().isBlank() ? username : password).requestFocusInWindow();
            }
        });

        server.setText(serverAddress);
        username.setText(user == null ? "" : user);
        remember.setSelected(settings.rememberMe());
        styleFields();
        styleButtons();
        buildChecklist();

        ButtonGroup modes = new ButtonGroup();
        modes.add(signInTab);
        modes.add(createTab);
        signInTab.setSelected(true);
        signInTab.addActionListener(e -> setMode(false));
        createTab.addActionListener(e -> setMode(true));

        getRootPane().setDefaultButton(submit);
        getRootPane().registerKeyboardAction(e -> close(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        setContentPane(content());
        setMode(false);
        setResizable(false);
        setLocationRelativeTo(null);
    }

    /**
     * Shows the sign-in window and waits until the user has signed in (returns
     * the session) or cancelled (returns null). Call on the event thread.
     *
     * @param serverAddress the server to show, or null for the remembered one
     * @param user          the username to show, or null for the remembered one
     */
    public static Session show(ClientSettings settings, KnownServers knownServers, String serverAddress,
            String user) {
        String shownServer = serverAddress != null ? serverAddress : settings.lastServer("localhost:9090");
        String shownUser = user != null ? user : settings.lastUsername();
        LoginDialog dialog = new LoginDialog(settings, knownServers, shownServer, shownUser);
        dialog.setVisible(true); // modal: returns once the dialog is closed
        return dialog.session;
    }

    private boolean creating() {
        return createTab.isSelected();
    }

    private void setMode(boolean create) {
        createTab.setSelected(create);
        signInTab.setSelected(!create);
        confirmCaption.setVisible(create);
        confirm.setVisible(create);
        checklist.setVisible(create);
        submit.setText(create ? "Create account" : "Sign in");
        password.putClientProperty("JTextField.placeholderText", create ? "Choose a password" : "Password");
        username.putClientProperty("JTextField.placeholderText", create ? "Pick a username" : "Your username");
        setTitle(create ? "TradeCore: create an account" : "TradeCore: sign in");
        confirm.setText("");
        clearError();
        updateChecklist();
        pack();
    }

    // ---- layout ----

    private JPanel content() {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.APP_BG);
        root.setBorder(BorderFactory.createEmptyBorder(26, 32, 22, 32));
        root.add(header(), BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        Theme.card(form);
        form.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.CARD_BORDER, 1, true),
                BorderFactory.createEmptyBorder(16, 20, 18, 20)));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        int row = 0;

        JPanel tabs = new JPanel(new GridLayout(1, 2, 0, 0));
        tabs.setOpaque(false);
        tabs.add(signInTab);
        tabs.add(createTab);
        c.gridy = row++;
        c.insets = new Insets(0, 0, 16, 0);
        form.add(tabs, c);

        row = addField(form, c, row, Theme.title("Server"), server, 14);
        row = addField(form, c, row, Theme.title("Username"), username, 14);
        row = addField(form, c, row, Theme.title("Password"), password, 4);
        c.gridy = row++;
        c.insets = new Insets(0, 0, 8, 0);
        form.add(capsLock, c);
        row = addField(form, c, row, confirmCaption, confirm, 8);
        c.gridy = row++;
        c.insets = new Insets(0, 2, 12, 0);
        form.add(checklist, c);

        c.gridy = row++;
        c.insets = new Insets(0, 0, 6, 0);
        form.add(remember, c);

        c.gridy = row++;
        c.insets = new Insets(4, 0, 2, 0);
        form.add(status, c);
        c.gridy = row++;
        c.fill = GridBagConstraints.NONE;
        c.anchor = GridBagConstraints.WEST;
        c.insets = new Insets(0, 0, 10, 0);
        form.add(switchMode, c);
        c.fill = GridBagConstraints.HORIZONTAL;

        JPanel buttons = new JPanel(new GridLayout(1, 2, 10, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(submit);
        c.gridy = row++;
        c.insets = new Insets(0, 0, 0, 0);
        form.add(buttons, c);
        root.add(form, BorderLayout.CENTER);

        JLabel note = new JLabel("<html><div style='text-align:center; width:290px'>"
                + "🔒 Your password is encrypted before it leaves this computer.<br>"
                + "First time here? Choose <b>Create account</b>: new traders get practice money and "
                + "shares to trade with.</div></html>", JLabel.CENTER);
        note.setForeground(Theme.MUTED);
        note.setFont(note.getFont().deriveFont(11.5f));
        note.setBorder(BorderFactory.createEmptyBorder(14, 0, 0, 0));
        root.add(note, BorderLayout.SOUTH);
        return root;
    }

    private static JPanel header() {
        JPanel header = new JPanel(new GridBagLayout());
        header.setOpaque(false);
        JLabel mark = new JLabel("▲");
        mark.setForeground(Theme.UP);
        mark.setFont(mark.getFont().deriveFont(Font.BOLD, 26f));
        JLabel name = new JLabel("TradeCore");
        name.setForeground(Theme.TEXT);
        name.setFont(name.getFont().deriveFont(Font.BOLD, 26f));
        JLabel subtitle = new JLabel("Practice trading on a live, simulated stock exchange");
        subtitle.setForeground(Theme.MUTED);
        subtitle.setFont(subtitle.getFont().deriveFont(13f));
        GridBagConstraints h = new GridBagConstraints();
        h.gridx = 0;
        h.gridy = 0;
        h.insets = new Insets(0, 0, 0, 8);
        header.add(mark, h);
        h.gridx = 1;
        h.insets = new Insets(0, 0, 0, 0);
        header.add(name, h);
        h.gridx = 0;
        h.gridy = 1;
        h.gridwidth = 2;
        h.insets = new Insets(4, 0, 18, 0);
        header.add(subtitle, h);
        return header;
    }

    private static int addField(JPanel form, GridBagConstraints c, int row, JLabel caption, JComponent field,
            int gapAfter) {
        c.gridy = row++;
        c.insets = new Insets(0, 0, 5, 0);
        form.add(caption, c);
        c.gridy = row++;
        c.insets = new Insets(0, 0, gapAfter, 0);
        form.add(field, c);
        return row;
    }

    private void styleFields() {
        server.putClientProperty("JTextField.placeholderText", "localhost:9090");
        server.setToolTipText("The exchange's address. Use localhost:9090 when the server runs on this computer.");
        username.setToolTipText("Usernames are public: they appear on the leaderboard.");
        for (JPasswordField field : new JPasswordField[] {password, confirm}) {
            field.putClientProperty("JPasswordField.showRevealButton", true);
            field.addKeyListener(new KeyAdapter() {
                @Override
                public void keyReleased(KeyEvent e) {
                    updateCapsLock();
                }
            });
            field.addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    updateCapsLock();
                }
            });
        }
        confirm.putClientProperty("JTextField.placeholderText", "Type it again");
        for (JTextField field : new JTextField[] {server, username, password, confirm}) {
            field.setBackground(FIELD_BG);
            field.putClientProperty("JComponent.minimumHeight", 34);
            field.putClientProperty("FlatLaf.style", "arc: 10");
            field.putClientProperty("JTextField.showClearButton", !(field instanceof JPasswordField));
            field.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent e) {
                    edited();
                }

                @Override
                public void removeUpdate(DocumentEvent e) {
                    edited();
                }

                @Override
                public void changedUpdate(DocumentEvent e) {
                    edited();
                }
            });
        }
        capsLock.setForeground(Theme.MINE);
        capsLock.setFont(capsLock.getFont().deriveFont(12f));
        capsLock.setVisible(false);
        remember.setOpaque(false);
        remember.setForeground(Theme.MUTED);
        remember.setToolTipText("Fills in the server and username next time. Your password is never saved.");
        status.setForeground(Theme.DOWN);
        status.setFont(status.getFont().deriveFont(12.5f));
    }

    private void styleButtons() {
        String segment = "arc: 10; borderWidth: 0; focusWidth: 0; background: #1E222D; foreground: #8B94A7;"
                + " selectedBackground: #2A2E39; selectedForeground: #D1D4DC; hoverBackground: #252A36";
        for (JToggleButton tab : new JToggleButton[] {signInTab, createTab}) {
            tab.putClientProperty("FlatLaf.style", segment);
            tab.setPreferredSize(new Dimension(0, 32));
            tab.setFocusable(false);
            tab.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }
        submit.putClientProperty("FlatLaf.style", "arc: 10; background: #26A69A; foreground: #FFFFFF;"
                + " hoverBackground: #2BB8AB; pressedBackground: #1F8F84; borderWidth: 0; focusWidth: 0;"
                + " default.background: #26A69A; default.foreground: #FFFFFF; default.hoverBackground: #2BB8AB;"
                + " default.pressedBackground: #1F8F84; default.borderWidth: 0");
        submit.setFont(submit.getFont().deriveFont(Font.BOLD));
        submit.setPreferredSize(new Dimension(0, 36));
        submit.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        submit.addActionListener(e -> submit());
        cancel.setPreferredSize(new Dimension(0, 36));
        cancel.putClientProperty("FlatLaf.style", "arc: 10");
        cancel.addActionListener(e -> close());
        switchMode.putClientProperty("FlatLaf.style", "borderWidth: 0; focusWidth: 0; background: null;"
                + " foreground: #58A6FF; hoverBackground: null; margin: 0,0,0,0");
        switchMode.setContentAreaFilled(false);
        switchMode.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        switchMode.setVisible(false);
        switchMode.addActionListener(e -> {
            boolean toCreate = !creating();
            String keepUser = username.getText();
            setMode(toCreate);
            username.setText(keepUser);
            password.setText("");
            password.requestFocusInWindow();
        });
    }

    private void buildChecklist() {
        checklist.setOpaque(false);
        for (PasswordRule rule : PasswordRule.values()) {
            JLabel label = new JLabel();
            label.setFont(label.getFont().deriveFont(12f));
            ruleLabels.put(rule, label);
            checklist.add(label);
        }
        matchLabel.setFont(matchLabel.getFont().deriveFont(12f));
        checklist.add(matchLabel);
    }

    // ---- live feedback ----

    private void edited() {
        clearError();
        updateChecklist();
    }

    /** Ticks off each password rule as it is met, and whether the two passwords match. */
    private void updateChecklist() {
        char[] typed = password.getPassword();
        char[] again = confirm.getPassword();
        try {
            for (PasswordRule rule : PasswordRule.values()) {
                boolean met = AccountRules.meets(rule, username.getText(), typed);
                JLabel label = ruleLabels.get(rule);
                label.setText((met ? DONE : TODO) + "  " + rule.description());
                label.setForeground(met ? Theme.UP : Theme.MUTED);
            }
            boolean matches = typed.length > 0 && Arrays.equals(typed, again);
            matchLabel.setText((matches ? DONE : TODO) + "  Both passwords match");
            matchLabel.setForeground(matches ? Theme.UP : Theme.MUTED);
        } finally {
            Arrays.fill(typed, '\0');
            Arrays.fill(again, '\0');
        }
    }

    private void updateCapsLock() {
        boolean on;
        try {
            on = Toolkit.getDefaultToolkit().getLockingKeyState(KeyEvent.VK_CAPS_LOCK);
        } catch (UnsupportedOperationException e) {
            on = false; // some platforms cannot tell
        }
        if (capsLock.isVisible() != on) {
            capsLock.setVisible(on);
            pack();
        }
    }

    // ---- signing in ----

    private void submit() {
        if (pending != null) {
            return;
        }
        Address address;
        try {
            address = Address.parse(server.getText());
        } catch (IllegalArgumentException e) {
            showError(server, e.getMessage());
            return;
        }
        String user = username.getText().strip();
        if (user.isEmpty()) {
            showError(username, "Enter your username.");
            return;
        }
        char[] secret = password.getPassword();
        if (secret.length == 0) {
            showError(password, creating() ? "Choose a password." : "Enter your password.");
            return;
        }
        boolean create = creating();
        if (create) {
            String problem = AccountRules.usernameProblem(user);
            if (problem != null) {
                Arrays.fill(secret, '\0');
                showError(username, problem);
                return;
            }
            if (!AccountRules.unmet(user, secret).isEmpty()) {
                Arrays.fill(secret, '\0');
                showError(password, "Your password doesn't meet every rule in the list yet.");
                return;
            }
            char[] again = confirm.getPassword();
            boolean same = Arrays.equals(secret, again);
            Arrays.fill(again, '\0');
            if (!same) {
                Arrays.fill(secret, '\0');
                showError(confirm, "The two passwords don't match.");
                return;
            }
        }

        boolean rememberMe = remember.isSelected();
        LoginRequest.Mode mode = create ? LoginRequest.Mode.CREATE_ACCOUNT : LoginRequest.Mode.SIGN_IN;
        setBusy(true);
        pending = new SwingWorker<>() {
            @Override
            protected Session doInBackground() throws IOException {
                SocketExchangeGateway gateway = new SocketExchangeGateway(address.host(), address.port());
                gateway.setServerVerifier((host, port, key) -> checkServerKey(address, key));
                try {
                    String traderId = gateway.connect(user, secret, mode);
                    return new Session(gateway, traderId, address.host(), address.port());
                } catch (IOException | RuntimeException e) {
                    gateway.close();
                    throw e;
                } finally {
                    Arrays.fill(secret, '\0');
                }
            }

            @Override
            protected void done() {
                pending = null;
                try {
                    session = get();
                    settings.signedIn(address.toString(), session.traderId(), rememberMe);
                    dispose();
                } catch (ExecutionException e) {
                    setBusy(false);
                    password.setText("");
                    confirm.setText("");
                    String message = friendly(e.getCause(), address);
                    showError(password, message);
                    offerSwitch(message);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    setBusy(false);
                }
            }
        };
        pending.execute();
    }

    /**
     * Runs on the worker thread before the password is sent. A server seen for
     * the first time is remembered; a changed key needs the trader's yes.
     */
    private void checkServerKey(Address address, byte[] key) throws IOException {
        String fingerprint = CredentialCipher.fingerprint(key);
        String where = address.toString();
        switch (knownServers.check(where, fingerprint)) {
            case SAME -> { }
            case NEW -> knownServers.remember(where, fingerprint);
            case CHANGED -> {
                if (!askToTrustChangedKey(where, knownServers.remembered(where), fingerprint)) {
                    throw new IOException("Sign-in stopped: the server at " + where
                            + " has a different key than last time.");
                }
                knownServers.remember(where, fingerprint);
            }
        }
    }

    private boolean askToTrustChangedKey(String where, String before, String now) throws IOException {
        boolean[] trusted = new boolean[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                String message = "<html><body style='width:380px'>"
                        + "<b>The exchange at " + where + " has a new identity.</b><br><br>"
                        + "Last time its key fingerprint was<br><tt>" + before + "</tt><br>"
                        + "and now it is<br><tt>" + now + "</tt><br><br>"
                        + "This is expected if the server was reinstalled or its key files were deleted. "
                        + "If not, another computer may be pretending to be the exchange, and you should not "
                        + "send it your password.<br><br>Trust the new key and sign in?</body></html>";
                int choice = JOptionPane.showConfirmDialog(this, message, "Server identity changed",
                        JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
                trusted[0] = choice == JOptionPane.YES_OPTION;
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Sign-in cancelled.", e);
        } catch (InvocationTargetException e) {
            throw new IOException("Sign-in cancelled.", e);
        }
        return trusted[0];
    }

    /** Turns a connection failure into a sentence for the user. */
    static String friendly(Throwable error, Address address) {
        String message = error == null || error.getMessage() == null ? "" : error.getMessage();
        if (message.startsWith("login refused: ")) {
            return sentence(message.substring("login refused: ".length()));
        }
        if (message.startsWith("Sign-in ")) {
            return message;
        }
        if (error instanceof java.net.ConnectException || error instanceof java.net.SocketTimeoutException
                || error instanceof java.net.UnknownHostException) {
            return "Can't reach the exchange at " + address + ". Is the server running?";
        }
        return message.isEmpty() ? "Sign-in failed." : "Sign-in failed: " + message;
    }

    private static String sentence(String text) {
        if (text.isEmpty()) {
            return "Sign-in failed.";
        }
        String capitalized = Character.toUpperCase(text.charAt(0)) + text.substring(1);
        return capitalized.endsWith(".") ? capitalized : capitalized + ".";
    }

    /** After "no account" or "name taken", offers the other mode in one click. */
    private void offerSwitch(String message) {
        if (message.contains("no account named")) {
            switchMode.setText("Create an account called " + username.getText().strip() + " instead →");
            switchMode.setVisible(true);
        } else if (message.contains("is taken")) {
            switchMode.setText("It's my account: sign in instead →");
            switchMode.setVisible(true);
        }
        pack();
    }

    private void setBusy(boolean busy) {
        for (JComponent field : new JComponent[] {server, username, password, confirm, signInTab, createTab, remember}) {
            field.setEnabled(!busy);
        }
        submit.setEnabled(!busy);
        submit.setText(busy ? (creating() ? "Creating account…" : "Signing in…")
                : (creating() ? "Create account" : "Sign in"));
        setCursor(Cursor.getPredefinedCursor(busy ? Cursor.WAIT_CURSOR : Cursor.DEFAULT_CURSOR));
        if (busy) {
            status.setText(" ");
            switchMode.setVisible(false);
        }
    }

    private void showError(JComponent field, String message) {
        status.setText("<html><body style='width:250px'>" + escape(message) + "</body></html>");
        field.putClientProperty("JComponent.outline", "error");
        field.requestFocusInWindow();
        pack();
    }

    private void clearError() {
        if (pending != null) {
            return;
        }
        status.setText(" ");
        if (switchMode.isVisible()) {
            switchMode.setVisible(false);
            pack();
        }
        for (JComponent field : new JComponent[] {server, username, password, confirm}) {
            field.putClientProperty("JComponent.outline", null);
        }
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private void close() {
        if (pending != null) {
            return; // let the sign-in finish or fail first
        }
        session = null;
        dispose();
    }
}
