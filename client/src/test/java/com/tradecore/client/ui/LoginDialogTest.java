package com.tradecore.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tradecore.client.ui.LoginDialog.Address;
import java.io.IOException;
import java.net.ConnectException;
import org.junit.jupiter.api.Test;

class LoginDialogTest {

    @Test
    void parsesHostAndOptionalPort() {
        assertEquals(new Address("localhost", 9090), Address.parse("localhost"));
        assertEquals(new Address("10.0.0.5", 9191), Address.parse(" 10.0.0.5:9191 "));
    }

    @Test
    void rejectsBadAddresses() {
        assertThrows(IllegalArgumentException.class, () -> Address.parse(""));
        assertThrows(IllegalArgumentException.class, () -> Address.parse("localhost:abc"));
        assertThrows(IllegalArgumentException.class, () -> Address.parse("localhost:70000"));
        assertThrows(IllegalArgumentException.class, () -> Address.parse(":9090"));
    }

    @Test
    void explainsFailuresInPlainWords() {
        Address address = new Address("localhost", 9090);
        assertEquals("Wrong username or password.",
                LoginDialog.friendly(new IOException("login refused: wrong username or password"), address));
        assertEquals("Can't reach the exchange at localhost:9090. Is the server running?",
                LoginDialog.friendly(new ConnectException("Connection refused"), address));
        assertEquals("Sign-in failed: boom", LoginDialog.friendly(new IOException("boom"), address));
    }

    @Test
    void serverMessagesArePassedOnAsSentences() {
        Address address = new Address("localhost", 9090);
        assertEquals("There is no account named bob. Check the spelling, or create an account.",
                LoginDialog.friendly(new IOException("login refused: There is no account named bob. Check the "
                        + "spelling, or create an account."), address));
        assertEquals("Sign-in stopped: the server at localhost:9090 has a different key than last time.",
                LoginDialog.friendly(new IOException("Sign-in stopped: the server at localhost:9090 has a different "
                        + "key than last time."), address));
    }
}
