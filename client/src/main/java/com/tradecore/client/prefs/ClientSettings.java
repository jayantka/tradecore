package com.tradecore.client.prefs;

import java.nio.file.Path;

/**
 * What the client remembers between runs: the last server and username (only
 * if the trader ticked "Remember me"), and which help it has already shown. It
 * never stores passwords.
 */
public final class ClientSettings {

    private final SettingsFile file;

    public ClientSettings(Path file) {
        this.file = new SettingsFile(file, "TradeCore client settings");
    }

    /** The settings in the user's TradeCore folder. */
    public static ClientSettings load() {
        return new ClientSettings(SettingsFile.home().resolve("client.properties"));
    }

    public String lastServer(String fallback) {
        String server = file.get("server");
        return server == null || server.isBlank() ? fallback : server;
    }

    public String lastUsername() {
        String user = file.get("username");
        return user == null ? "" : user;
    }

    public boolean rememberMe() {
        return !"false".equals(file.get("remember"));
    }

    /** After a successful sign-in: keeps the server and username, or forgets them. */
    public void signedIn(String server, String username, boolean remember) {
        file.put("remember", Boolean.toString(remember));
        file.put("server", remember ? server : null);
        file.put("username", remember ? username : null);
    }

    /** Whether to open the getting-started guide when this trader signs in. */
    public boolean showGuideAtSignIn(String traderId) {
        return !"false".equals(file.get("guide." + traderId));
    }

    public void setShowGuideAtSignIn(String traderId, boolean show) {
        file.put("guide." + traderId, Boolean.toString(show));
    }

    /** Whether the order ticket asks "Send this order?" before sending. On by default. */
    public boolean confirmOrders() {
        return !"false".equals(file.get("confirm.orders"));
    }

    public void setConfirmOrders(boolean confirm) {
        file.put("confirm.orders", Boolean.toString(confirm));
    }
}
