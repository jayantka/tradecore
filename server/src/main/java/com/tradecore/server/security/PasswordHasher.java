package com.tradecore.server.security;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Salted SHA-256 password digests. Each password gets its own random salt, so
 * equal passwords store different digests and a precomputed table is useless.
 * The digest is repeated {@link #ITERATIONS} times to slow down guessing.
 * Only the salt and digest are stored, never the password.
 */
public final class PasswordHasher {

    public static final int SALT_BYTES = 16;
    public static final int ITERATIONS = 10_000;

    private final SecureRandom random = new SecureRandom();

    public byte[] newSalt() {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        return salt;
    }

    /** SHA-256 of salt + password, then rehashed with the salt {@link #ITERATIONS} - 1 more times. */
    public byte[] hash(char[] password, byte[] salt) {
        MessageDigest sha256 = sha256();
        ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
        byte[] passwordBytes = Arrays.copyOfRange(encoded.array(), encoded.position(), encoded.limit());
        try {
            sha256.update(salt);
            sha256.update(passwordBytes);
            byte[] digest = sha256.digest();
            for (int i = 1; i < ITERATIONS; i++) {
                sha256.update(salt);
                sha256.update(digest);
                digest = sha256.digest();
            }
            return digest;
        } finally {
            Arrays.fill(passwordBytes, (byte) 0);
            Arrays.fill(encoded.array(), (byte) 0);
        }
    }

    /** Compares in constant time, so response timing reveals nothing about the digest. */
    public boolean matches(char[] password, byte[] salt, byte[] expectedHash) {
        if (salt == null || expectedHash == null) {
            return false;
        }
        return MessageDigest.isEqual(hash(password, salt), expectedHash);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }
}
