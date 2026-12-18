package com.tradecore.client.prefs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrefsTest {

    @TempDir
    Path dir;

    @Test
    void rememberedSignInSurvivesARestartAndForgettingClearsIt() {
        Path file = dir.resolve("client.properties");
        ClientSettings first = new ClientSettings(file);
        assertEquals("localhost:9090", first.lastServer("localhost:9090"));
        first.signedIn("10.0.0.5:9191", "alice", true);

        ClientSettings again = new ClientSettings(file);
        assertEquals("10.0.0.5:9191", again.lastServer("localhost:9090"));
        assertEquals("alice", again.lastUsername());
        assertTrue(again.rememberMe());

        again.signedIn("10.0.0.5:9191", "alice", false);
        ClientSettings forgotten = new ClientSettings(file);
        assertEquals("", forgotten.lastUsername());
        assertFalse(forgotten.rememberMe());
    }

    @Test
    void guideAndConfirmationsAreOnUntilTurnedOff() {
        ClientSettings settings = new ClientSettings(dir.resolve("client.properties"));
        assertTrue(settings.showGuideAtSignIn("alice"));
        assertTrue(settings.confirmOrders());
        settings.setShowGuideAtSignIn("alice", false);
        settings.setConfirmOrders(false);
        ClientSettings reloaded = new ClientSettings(dir.resolve("client.properties"));
        assertFalse(reloaded.showGuideAtSignIn("alice"));
        assertTrue(reloaded.showGuideAtSignIn("bob"), "per trader");
        assertFalse(reloaded.confirmOrders());
    }

    @Test
    void knownServersSpotAChangedKey() {
        KnownServers servers = new KnownServers(dir.resolve("known.properties"));
        assertEquals(KnownServers.Check.NEW, servers.check("LocalHost:9090", "AAAA BBBB"));
        servers.remember("LocalHost:9090", "AAAA BBBB");

        KnownServers reloaded = new KnownServers(dir.resolve("known.properties"));
        assertEquals(KnownServers.Check.SAME, reloaded.check("localhost:9090", "AAAA BBBB"));
        assertEquals(KnownServers.Check.CHANGED, reloaded.check("localhost:9090", "CCCC DDDD"));
        assertEquals("AAAA BBBB", reloaded.remembered("localhost:9090"));
    }

    @Test
    void anUnreadableFileIsIgnored() throws Exception {
        Path file = dir.resolve("client.properties");
        Files.writeString(file, "\\u00zz broken");
        assertEquals("fallback", new ClientSettings(file).lastServer("fallback"));
    }

    @Test
    void passwordsAreNeverWritten() throws Exception {
        Path file = dir.resolve("client.properties");
        new ClientSettings(file).signedIn("localhost:9090", "alice", true);
        assertFalse(Files.readString(file).toLowerCase().contains("password"));
    }
}
