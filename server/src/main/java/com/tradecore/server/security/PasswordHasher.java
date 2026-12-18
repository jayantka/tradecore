package com.tradecore.server.security;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Arrays;

/**
 * Stores passwords as salted, stretched message digests, using only the
 * {@code java.security} tools from the Java Security lecture:
 *
 * <ul>
 *   <li><b>Digest</b>: SHA-256 is a one-way hash, so the stored value cannot be turned back into the password.</li>
 *   <li><b>Salt</b>: 16 random bytes from {@link SecureRandom} per password, so two traders with the same
 *       password get different hashes and precomputed tables of hashes are useless.</li>
 *   <li><b>Stretching</b>: the digest is repeated {@value #DEFAULT_ROUNDS} times. The lecture's warning is that
 *       an attacker "can iterate through plaintext passwords, hash them, and match with the hash". Repeating
 *       the digest makes every one of those guesses that many times more expensive, while one honest login
 *       still takes only a few hundredths of a second.</li>
 * </ul>
 *
 * <p><b>Stored format.</b> {@code [version 1][rounds as 4 bytes][32-byte digest]}, 37 bytes, so the number of
 * rounds travels with the hash and can be raised later. Hashes from the first version of TradeCore (a bare
 * 32-byte digest of 10,000 rounds) still verify, and {@link #needsRehash} upgrades them at the next login.
 */
public final class PasswordHasher {

    public static final int SALT_BYTES = 16;
    public static final int DEFAULT_ROUNDS = 200_000;
    /** Lets tests use fewer rounds: {@code -Dtradecore.password.rounds=...}. */
    public static final String ROUNDS_PROPERTY = "tradecore.password.rounds";

    static final byte VERSION = 1;
    static final int DIGEST_BYTES = 32;
    static final int ENCODED_BYTES = 1 + Integer.BYTES + DIGEST_BYTES;
    static final int LEGACY_ROUNDS = 10_000;
    private static final int MIN_ROUNDS = 1_000;

    private final SecureRandom random = new SecureRandom();
    private final int rounds;

    public PasswordHasher() {
        this(Integer.getInteger(ROUNDS_PROPERTY, DEFAULT_ROUNDS));
    }

    public PasswordHasher(int rounds) {
        if (rounds < MIN_ROUNDS) {
            throw new IllegalArgumentException("too few rounds: " + rounds);
        }
        this.rounds = rounds;
    }

    public byte[] newSalt() {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        return salt;
    }

    /** Hashes a password with this hasher's number of rounds, in the stored format. */
    public byte[] hash(char[] password, byte[] salt) {
        byte[] digest = stretch(password, salt, rounds);
        try {
            return ByteBuffer.allocate(ENCODED_BYTES).put(VERSION).putInt(rounds).put(digest).array();
        } finally {
            Arrays.fill(digest, (byte) 0);
        }
    }

    /** Compares in constant time ({@link MessageDigest#isEqual}), so timing reveals nothing. */
    public boolean matches(char[] password, byte[] salt, byte[] storedHash) {
        if (salt == null || storedHash == null) {
            return false;
        }
        if (storedHash.length == DIGEST_BYTES) {
            return MessageDigest.isEqual(stretch(password, salt, LEGACY_ROUNDS), storedHash);
        }
        if (storedHash.length != ENCODED_BYTES || storedHash[0] != VERSION) {
            return false;
        }
        int storedRounds = ByteBuffer.wrap(storedHash, 1, Integer.BYTES).getInt();
        if (storedRounds < MIN_ROUNDS) {
            return false;
        }
        byte[] expected = Arrays.copyOfRange(storedHash, 1 + Integer.BYTES, ENCODED_BYTES);
        return MessageDigest.isEqual(stretch(password, salt, storedRounds), expected);
    }

    /** True for first-version hashes and for hashes made with fewer rounds than this hasher uses. */
    public boolean needsRehash(byte[] storedHash) {
        if (storedHash == null || storedHash.length != ENCODED_BYTES || storedHash[0] != VERSION) {
            return true;
        }
        return ByteBuffer.wrap(storedHash, 1, Integer.BYTES).getInt() < rounds;
    }

    /** SHA-256 of salt + password, then of salt + the previous digest, {@code rounds} times in all. */
    static byte[] stretch(char[] password, byte[] salt, int rounds) {
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
        ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password));
        byte[] passwordBytes = Arrays.copyOfRange(encoded.array(), encoded.position(), encoded.limit());
        try {
            sha256.update(salt);
            sha256.update(passwordBytes);
            byte[] digest = sha256.digest();
            for (int i = 1; i < rounds; i++) {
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
}
