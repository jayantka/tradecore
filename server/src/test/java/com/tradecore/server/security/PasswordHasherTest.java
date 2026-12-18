package com.tradecore.server.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class PasswordHasherTest {

    /** Few rounds keep the tests fast; the format and checks are the same at any number of rounds. */
    private final PasswordHasher hasher = new PasswordHasher(10_000);

    @Test
    void rightPasswordMatchesWrongOneDoesNot() {
        byte[] salt = hasher.newSalt();
        byte[] hash = hasher.hash("hunter22".toCharArray(), salt);
        assertEquals(37, hash.length, "version byte, round count, 32-byte SHA-256 digest");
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
    void oldSha256HashesStillVerifyAndAreFlaggedForUpgrade() {
        byte[] salt = hasher.newSalt();
        byte[] legacy = PasswordHasher.stretch("hunter22".toCharArray(), salt, 10_000);
        assertEquals(32, legacy.length);
        assertTrue(hasher.matches("hunter22".toCharArray(), salt, legacy));
        assertFalse(hasher.matches("hunter23".toCharArray(), salt, legacy));
        assertTrue(hasher.needsRehash(legacy));
        assertFalse(hasher.needsRehash(hasher.hash("hunter22".toCharArray(), salt)));
    }

    @Test
    void raisingTheWorkFactorKeepsOldHashesValidButUpgradesThem() {
        byte[] salt = hasher.newSalt();
        byte[] weaker = hasher.hash("hunter22".toCharArray(), salt);
        PasswordHasher stronger = new PasswordHasher(20_000);
        assertTrue(stronger.matches("hunter22".toCharArray(), salt, weaker), "the number of rounds is read from the hash");
        assertTrue(stronger.needsRehash(weaker));
    }

    @Test
    void malformedStoredHashesNeverMatch() {
        byte[] salt = hasher.newSalt();
        byte[] hash = hasher.hash("hunter22".toCharArray(), salt);
        hash[0] = 9; // unknown version
        assertFalse(hasher.matches("hunter22".toCharArray(), salt, hash));
        assertFalse(hasher.matches("hunter22".toCharArray(), salt, new byte[5]));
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
