package com.tradecore.client.ui;

import com.tradecore.common.gateway.SocketExchangeGateway;
import com.tradecore.common.protocol.Message;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;

/**
 * The sign-in window shown before the trading desk: server, username and
 * password. Signing in runs off the event thread, so the window stays
 * responsive; a refused login or an unreachable server is shown in the window
 * and the user can try again.
 */
public final class LoginDialog extends JDialog {

    /** A signed-in session: the connected gateway and where it is connected to. */
    public record Session(SocketExchangeGateway gateway, String traderId, String host, int port) {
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
    }

    private static final Color FIELD_BG = new Color(0x2A2E39);

    private final JTextField server = new JTextField(22);
    private final JTextField username = new JTextField(22);
    private final JPasswordField password = new JPasswordField(22);
    private final JLabel status = new JLabel(" ");
    private final JButton signIn = new JButton("Sign in");
    private final JButton cancel = new JButton("Cancel");
    private Session session;
    private SwingWorker<Session, Void> pending;

    private LoginDialog(String serverAddress, String user) {
        super((java.awt.Frame) null, "TradeCore — Sign in", true);
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                close();
            }
        });

        server.setText(serverAddress);
        username.setText(user == null ? "" : user);
        server.putClientProperty("JTextField.placeholderText", "localhost:9090");
        username.putClientProperty("JTextField.placeholderText", "Your trader name");
        password.putClientProperty("JTextField.placeholderText", "Password");
        password.putClientProperty("JPasswordField.showRevealButton", true);
        for (JTextField field : new JTextField[] {server, username, password}) {
            field.setBackground(FIELD_BG);
            field.putClientProperty("JComponent.minimumHeight", 34);
            field.putClientProperty("FlatLaf.style", "arc: 10");
            field.putClientProperty("JTextField.showClearButton", field != password);
            field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                @Override
                public void insertUpdate(javax.swing.event.DocumentEvent e) {
                    clearError();
                }

                @Override
                public void removeUpdate(javax.swing.event.DocumentEvent e) {
                    clearError();
                }

                @Override
                public void changedUpdate(javax.swing.event.DocumentEvent e) {
                    clearError();
                }
            });
        }

        signIn.putClientProperty("FlatLaf.style", "arc: 10; background: #26A69A; foreground: #FFFFFF;"
                + " hoverBackground: #2BB8AB; pressedBackground: #1F8F84; borderWidth: 0; focusWidth: 0;"
                + " default.background: #26A69A; default.foreground: #FFFFFF; default.hoverBackground: #2BB8AB;"
                + " default.pressedBackground: #1F8F84; default.borderWidth: 0");
        signIn.setFont(signIn.getFont().deriveFont(Font.BOLD));
        signIn.setPreferredSize(new Dimension(0, 36));
        signIn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        signIn.addActionListener(e -> submit());
        cancel.setPreferredSize(new Dimension(0, 36));
        cancel.putClientProperty("FlatLaf.style", "arc: 10");
        cancel.addActionListener(e -> close());
        getRootPane().setDefaultButton(signIn);
        getRootPane().registerKeyboardAction(e -> close(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        status.setForeground(Theme.DOWN);
        status.setFont(status.getFont().deriveFont(12f));

        setContentPane(content());
        pack();
        setResizable(false);
        setLocationRelativeTo(null);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowOpened(WindowEvent e) {
                (username.getText().isBlank() ? username : password).requestFocusInWindow();
            }
        });
    }

    /**
     * Shows the sign-in window and waits until the user has signed in (returns
     * the session) or cancelled (returns null). Call on the event thread.
     */
    public static Session show(String serverAddress, String user) {
        LoginDialog dialog = new LoginDialog(serverAddress, user);
        dialog.setVisible(true); // modal: returns once the dialog is closed
        return dialog.session;
    }

    private JPanel content() {
        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.APP_BG);
        root.setBorder(BorderFactory.createEmptyBorder(28, 32, 24, 32));

        JPanel header = new JPanel(new GridBagLayout());
        header.setOpaque(false);
        JLabel mark = new JLabel("▲");
        mark.setForeground(Theme.UP);
        mark.setFont(mark.getFont().deriveFont(Font.BOLD, 26f));
        JLabel name = new JLabel("TradeCore");
        name.setForeground(Theme.TEXT);
        name.setFont(name.getFont().deriveFont(Font.BOLD, 26f));
        JLabel subtitle = new JLabel("Sign in to the exchange");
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
        h.insets = new Insets(4, 0, 22, 0);
        header.add(subtitle, h);
        root.add(header, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        Theme.card(form);
        form.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.CARD_BORDER, 1, true),
                BorderFactory.createEmptyBorder(18, 20, 18, 20)));
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        int row = 0;
        row = addField(form, c, row, "Server", server);
        row = addField(form, c, row, "Username", username);
        row = addField(form, c, row, "Password", password);

        c.gridy = row++;
        c.insets = new Insets(2, 0, 10, 0);
        form.add(status, c);

        JPanel buttons = new JPanel(new java.awt.GridLayout(1, 2, 10, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(signIn);
        c.gridy = row++;
        c.insets = new Insets(0, 0, 0, 0);
        form.add(buttons, c);
        root.add(form, BorderLayout.CENTER);

        JLabel note = new JLabel("<html><div style='text-align:center'>New here? Pick a username and password:"
                + "<br>your account is created on first sign-in.</div></html>", JLabel.CENTER);
        note.setForeground(Theme.MUTED);
        note.setFont(note.getFont().deriveFont(11.5f));
        note.setBorder(BorderFactory.createEmptyBorder(16, 0, 0, 0));
        root.add(note, BorderLayout.SOUTH);
        return root;
    }

    private static int addField(JPanel form, GridBagConstraints c, int row, String label, JComponent field) {
        JLabel caption = Theme.title(label);
        c.gridy = row++;
        c.insets = new Insets(0, 0, 5, 0);
        form.add(caption, c);
        c.gridy = row++;
        c.insets = new Insets(0, 0, 14, 0);
        form.add(field, c);
        return row;
    }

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
            showError(password, "Enter your password.");
            return;
        }

        setBusy(true);
        pending = new SwingWorker<>() {
            @Override
            protected Session doInBackground() throws IOException {
                SocketExchangeGateway gateway = new SocketExchangeGateway(address.host(), address.port());
                try {
                    String traderId = gateway.connect(user, secret);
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
                    dispose();
                } catch (ExecutionException e) {
                    setBusy(false);
                    password.setText("");
                    showError(password, friendly(e.getCause(), address));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    setBusy(false);
                }
            }
        };
        pending.execute();
    }

    /** Turns a connection failure into a sentence for the user. */
    static String friendly(Throwable error, Address address) {
        String message = error == null || error.getMessage() == null ? "" : error.getMessage();
        if (message.startsWith("login refused: ")) {
            String reason = message.substring("login refused: ".length());
            return Character.toUpperCase(reason.charAt(0)) + reason.substring(1) + ".";
        }
        if (error instanceof java.net.ConnectException || error instanceof java.net.SocketTimeoutException
                || error instanceof java.net.UnknownHostException) {
            return "Can't reach the exchange at " + address.host() + ":" + address.port() + ". Is the server running?";
        }
        return message.isEmpty() ? "Sign-in failed." : "Sign-in failed: " + message;
    }

    private void setBusy(boolean busy) {
        server.setEnabled(!busy);
        username.setEnabled(!busy);
        password.setEnabled(!busy);
        signIn.setEnabled(!busy);
        signIn.setText(busy ? "Signing in…" : "Sign in");
        setCursor(Cursor.getPredefinedCursor(busy ? Cursor.WAIT_CURSOR : Cursor.DEFAULT_CURSOR));
        if (busy) {
            status.setText(" ");
        }
    }

    private void showError(JComponent field, String message) {
        status.setText(message);
        field.putClientProperty("JComponent.outline", "error");
        field.requestFocusInWindow();
    }

    private void clearError() {
        if (pending != null) {
            return;
        }
        status.setText(" ");
        for (JComponent field : new JComponent[] {server, username, password}) {
            field.putClientProperty("JComponent.outline", null);
        }
    }

    private void close() {
        if (pending != null) {
            return; // let the sign-in finish or fail first
        }
        session = null;
        dispose();
    }
}
