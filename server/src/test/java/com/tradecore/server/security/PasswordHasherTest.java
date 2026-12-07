package com.tradecore.server.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher();

    @Test
    void rightPasswordMatchesWrongOneDoesNot() {
        byte[] salt = hasher.newSalt();
        byte[] hash = hasher.hash("hunter22".toCharArray(), salt);
        assertEquals(32, hash.length, "SHA-256 digest");
        assertTrue(hasher.matches("hunter22".toCharArray(), salt, hash));
        assertFalse(hasher.matches("hunter23".toCharArray(), salt, hash));
        assertFalse(hasher.matches("hunter22".toCharArray(), hasher.newSalt(), hash));
    }

    @Test
    void samePasswordGetsDifferentDigestsUnderDifferentSalts() {
        byte[] a = hasher.hash("pässwörd".toCharArray(), hasher.newSalt());
        byte[] b = hasher.hash("pässwörd".toCharArray(), hasher.newSalt());
        assertFalse(Arrays.equals(a, b));
    }

    @Test
    void missingStoredValuesNeverMatch() {
        assertFalse(hasher.matches("x".toCharArray(), null, new byte[32]));
        assertFalse(hasher.matches("x".toCharArray(), hasher.newSalt(), null));
        assertNotEquals(0, hasher.newSalt().length);
    }

    @Test
    void throttleLocksAfterRepeatedFailuresAndUnlocksLater() {
        AtomicLong now = new AtomicLong(1_000);
        LoginThrottle throttle = new LoginThrottle(now::get);
        for (int i = 1; i < LoginThrottle.MAX_FAILURES; i++) {
            throttle.recordFailure("alice");
            assertFalse(throttle.isLocked("alice"));
        }
        throttle.recordFailure("alice");
        assertTrue(throttle.isLocked("alice"));
        assertFalse(throttle.isLocked("bob"));

        now.addAndGet(LoginThrottle.LOCKOUT_MILLIS);
        assertFalse(throttle.isLocked("alice"));
        throttle.recordFailure("alice");
        assertFalse(throttle.isLocked("alice"), "counting restarts after a lockout");

        throttle.recordSuccess("alice");
        for (int i = 1; i < LoginThrottle.MAX_FAILURES; i++) {
            throttle.recordFailure("alice");
        }
        assertFalse(throttle.isLocked("alice"), "success cleared the earlier failure");
    }
}
