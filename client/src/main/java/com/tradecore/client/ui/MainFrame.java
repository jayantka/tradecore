package com.tradecore.client.ui;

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

    public MainFrame(TradingDesk desk, List<String> symbols, Runnable onExit) {
        super("TradeCore");
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                onExit.run();
            }
        });
        setJMenuBar(menus(desk, symbols, onExit));
        setContentPane(desk);
        setSize(1440, 900);
        setMinimumSize(new java.awt.Dimension(1100, 720));
        setLocationRelativeTo(null);
    }

    private JMenuBar menus(TradingDesk desk, List<String> symbols, Runnable onExit) {
        int shortcut = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem exit = new JMenuItem("Exit");
        exit.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_Q, shortcut));
        exit.addActionListener(e -> onExit.run());
        file.add(exit);
        bar.add(file);

        JMenu marketMenu = new JMenu("Market");
        ButtonGroup group = new ButtonGroup();
        for (int i = 0; i < symbols.size(); i++) {
            String symbol = symbols.get(i);
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(symbol, symbol.equals(desk.selectedSymbol()));
            if (i < 9) {
                item.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, shortcut));
            }
            item.addActionListener(e -> desk.selectSymbol(symbol));
            group.add(item);
            marketMenu.add(item);
        }
        bar.add(marketMenu);

        JMenu help = new JMenu("Help");
        JMenuItem about = new JMenuItem("About TradeCore");
        about.addActionListener(e -> JOptionPane.showMessageDialog(this,
                "TradeCore: real-time stock exchange and algorithmic trading platform\nCS6103 final project",
                "About TradeCore", JOptionPane.INFORMATION_MESSAGE));
        help.add(about);
        bar.add(help);
        return bar;
    }
}
