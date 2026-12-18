package com.tradecore.client.prefs;

import java.nio.file.Path;
import java.util.Locale;

/**
 * Fingerprints of the exchange servers this computer has signed in to, like
 * SSH's {@code known_hosts}. The first sign-in to a server remembers its key's
 * fingerprint (a message digest, as in the Java Security lecture). From then on
 * a different key at the same address means something changed: the server was
 * reinstalled, or another machine is pretending to be it. The sign-in window
 * then asks before sending the password.
 */
public final class KnownServers {

    /** What a server's key means compared with last time. */
    public enum Check {
        /** Never signed in here before. */
        NEW,
        /** Same key as last time. */
        SAME,
        /** A different key than last time: ask the trader. */
        CHANGED
    }

    private final SettingsFile file;

    public KnownServers(Path file) {
        this.file = new SettingsFile(file, "TradeCore servers and their key fingerprints");
    }

    public static KnownServers load() {
        return new KnownServers(SettingsFile.home().resolve("known-servers.properties"));
    }

    public Check check(String server, String fingerprint) {
        String known = file.get(key(server));
        if (known == null) {
            return Check.NEW;
        }
        return known.equals(fingerprint) ? Check.SAME : Check.CHANGED;
    }

    /** The fingerprint remembered for {@code server}, or null. */
    public String remembered(String server) {
        return file.get(key(server));
    }

    public void remember(String server, String fingerprint) {
        file.put(key(server), fingerprint);
    }

    private static String key(String server) {
        return server.strip().toLowerCase(Locale.ROOT);
    }
}
