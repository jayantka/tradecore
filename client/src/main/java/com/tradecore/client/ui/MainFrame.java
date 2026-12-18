package com.tradecore.client.ui;

import com.tradecore.client.prefs.ClientSettings;
import com.tradecore.common.model.CompanyNames;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.List;
import javax.swing.ButtonGroup;
import javax.swing.JFrame;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.KeyStroke;
import javax.swing.WindowConstants;

/** Application window: menus around the trading desk. */
public final class MainFrame extends JFrame {

    private final ClientSettings settings;
    private final String traderId;
    private GuideDialog guide;

    /**
     * @param traderId  who is signed in, shown in the title bar
     * @param onSignOut closes this desk and returns to the sign-in window; null
     *                  when there is nothing to sign out of (the simulated market)
     */
    public MainFrame(TradingDesk desk, List<String> symbols, String traderId, Runnable onSignOut, Runnable onExit,
            ClientSettings settings) {
        super("TradeCore: " + traderId);
        this.settings = settings;
        this.traderId = traderId;
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                onExit.run();
            }
        });
        setJMenuBar(menus(desk, symbols, traderId, onSignOut, onExit));
        setContentPane(desk);
        setSize(1440, 900);
        setMinimumSize(new java.awt.Dimension(1100, 720));
        setLocationRelativeTo(null);
    }

    private JMenuBar menus(TradingDesk desk, List<String> symbols, String traderId, Runnable onSignOut,
            Runnable onExit) {
        int shortcut = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        if (onSignOut != null) {
            JMenuItem signedIn = new JMenuItem("Signed in as " + traderId);
            signedIn.setEnabled(false);
            file.add(signedIn);
            JMenuItem signOut = new JMenuItem("Sign Out / Switch User…");
            signOut.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_L, shortcut | KeyEvent.SHIFT_DOWN_MASK));
            signOut.addActionListener(e -> {
                int choice = JOptionPane.showConfirmDialog(this,
                        "Sign out " + traderId + "?\nYour open orders stay on the exchange.", "Sign out",
                        JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
                if (choice == JOptionPane.OK_OPTION) {
                    onSignOut.run();
                }
            });
            file.add(signOut);
            file.addSeparator();
        }
        JMenuItem exit = new JMenuItem("Exit");
        exit.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_Q, shortcut));
        exit.addActionListener(e -> onExit.run());
        file.add(exit);
        bar.add(file);

        JMenu marketMenu = new JMenu("Market");
        ButtonGroup group = new ButtonGroup();
        for (int i = 0; i < symbols.size(); i++) {
            String symbol = symbols.get(i);
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(CompanyNames.label(symbol),
                    symbol.equals(desk.selectedSymbol()));
            if (i < 9) {
                item.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, shortcut));
            }
            item.addActionListener(e -> desk.selectSymbol(symbol));
            group.add(item);
            marketMenu.add(item);
        }
        bar.add(marketMenu);

        JMenu help = new JMenu("Help");
        JMenuItem start = new JMenuItem("Getting Started Guide");
        start.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0));
        start.addActionListener(e -> openGuide(null));
        help.add(start);
        JMenuItem glossary = new JMenuItem("Glossary of Trading Terms");
        glossary.addActionListener(e -> openGuide("Glossary"));
        help.add(glossary);
        JMenuItem keys = new JMenuItem("Keyboard Shortcuts");
        keys.addActionListener(e -> JOptionPane.showMessageDialog(this, """
                F1  Getting started guide
                Ctrl/Cmd + 1 to 9  Switch to the first nine stocks
                Ctrl/Cmd + Shift + L  Sign out or switch user
                Ctrl/Cmd + Q  Exit
                Enter  Sign in (in the sign-in window)
                """, "Keyboard shortcuts", JOptionPane.INFORMATION_MESSAGE));
        help.add(keys);
        help.addSeparator();
        JMenuItem about = new JMenuItem("About TradeCore");
        about.addActionListener(e -> JOptionPane.showMessageDialog(this,
                "TradeCore: real-time stock exchange and algorithmic trading platform\nCS6103 final project",
                "About TradeCore", JOptionPane.INFORMATION_MESSAGE));
        help.add(about);
        bar.add(help);
        return bar;
    }

    /**
     * Opens the getting-started guide, or brings it to the front.
     *
     * @param topic the topic title to show, or null for wherever it was
     */
    public void openGuide(String topic) {
        if (guide == null || !guide.isDisplayable()) {
            guide = new GuideDialog(this, settings.showGuideAtSignIn(traderId),
                    show -> settings.setShowGuideAtSignIn(traderId, show));
        }
        if (topic != null) {
            guide.showTopic(topic);
        }
        guide.setVisible(true);
        guide.toFront();
    }
}
