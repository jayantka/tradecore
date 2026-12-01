package com.tradecore.client.ui;

import java.util.function.Consumer;
import javax.swing.SwingUtilities;

/** Moves callbacks from network or timer threads onto the Swing event thread. */
public final class Edt {

    private Edt() {
    }

    /** Wraps a listener so it always runs on the Swing event thread. */
    public static <T> Consumer<T> onEdt(Consumer<T> listener) {
        return value -> SwingUtilities.invokeLater(() -> listener.accept(value));
    }
}
