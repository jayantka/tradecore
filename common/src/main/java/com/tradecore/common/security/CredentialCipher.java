package com.tradecore.common.security;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Encrypts a password on the client so only the exchange can read it. This is
 * the hybrid scheme from the Java Security lecture (the way HTTPS works):
 *
 * <ol>
 *   <li>The client makes a fresh AES key with {@link KeyGenerator} and {@link SecureRandom}.</li>
 *   <li>It encrypts the password with that AES key ({@link Cipher}, fast symmetric encryption).</li>
 *   <li>It encrypts the AES key itself with the server's RSA public key (slow, but the key is short).</li>
 * </ol>
 *
 * The server reverses it with its private key. AES runs in GCM mode, which
 * also detects tampering, and the connection's nonce is mixed in as
 * "additional authenticated data", so the sealed password only opens on the
 * connection it was made for.
 *
 * <p>{@link #fingerprint} is a message digest of the server's public key: the
 * "digital fingerprint" from the same lecture. The client shows it and
 * remembers it, so a different machine pretending to be the exchange is noticed.
 */
public final class CredentialCipher {

    private static final String RSA = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
    private static final String AES = "AES/GCM/NoPadding";
    private static final int AES_BITS = 256;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final SecureRandom RANDOM = new SecureRandom();

    private CredentialCipher() {
    }

    /** A new RSA key pair for the exchange (2048-bit). */
    public static KeyPair newServerKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048, RANDOM);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("RSA is required by every Java platform", e);
        }
    }

    /** Random bytes for a {@code ServerHello} nonce. */
    public static byte[] newNonce() {
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        return nonce;
    }

    public static PublicKey decodePublicKey(byte[] encoded) throws GeneralSecurityException {
        if (encoded == null) {
            throw new GeneralSecurityException("no key");
        }
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded));
    }

    /** Encrypts {@code secret} for the holder of {@code serverKey}, bound to this connection's {@code nonce}. */
    public static SealedSecret seal(char[] secret, PublicKey serverKey, byte[] nonce) throws GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(AES_BITS, RANDOM);
        SecretKey aesKey = generator.generateKey();

        byte[] iv = new byte[IV_BYTES];
        RANDOM.nextBytes(iv);
        Cipher aes = Cipher.getInstance(AES);
        aes.init(Cipher.ENCRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, iv));
        aes.updateAAD(nonce);
        byte[] plain = toUtf8(secret);
        try {
            byte[] ciphertext = aes.doFinal(plain);
            Cipher rsa = Cipher.getInstance(RSA);
            rsa.init(Cipher.WRAP_MODE, serverKey, RANDOM);
            return new SealedSecret(rsa.wrap(aesKey), iv, ciphertext);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    /**
     * Decrypts a sealed password with the server's private key.
     *
     * @throws GeneralSecurityException if it was not sealed for this key and
     *         nonce, or was changed on the way
     */
    public static char[] open(SealedSecret sealed, PrivateKey serverKey, byte[] nonce)
            throws GeneralSecurityException {
        if (sealed == null || sealed.wrappedKey() == null || sealed.iv() == null || sealed.ciphertext() == null) {
            throw new GeneralSecurityException("no encrypted password");
        }
        Cipher rsa = Cipher.getInstance(RSA);
        rsa.init(Cipher.UNWRAP_MODE, serverKey);
        SecretKey aesKey = (SecretKey) rsa.unwrap(sealed.wrappedKey(), "AES", Cipher.SECRET_KEY);
        Cipher aes = Cipher.getInstance(AES);
        aes.init(Cipher.DECRYPT_MODE, aesKey, new GCMParameterSpec(TAG_BITS, sealed.iv()));
        aes.updateAAD(nonce);
        byte[] plain = aes.doFinal(sealed.ciphertext());
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(plain)).array().clone();
        } catch (CharacterCodingException e) {
            throw new GeneralSecurityException("password is not valid text", e);
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    /**
     * A short, readable digest of a public key, such as {@code 3F2A 91C0 ...}:
     * the first 16 bytes of its SHA-256 hash, in groups of two bytes.
     */
    public static String fingerprint(byte[] encodedKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(encodedKey);
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < 16; i++) {
                if (i > 0 && i % 2 == 0) {
                    out.append(' ');
                }
                out.append(String.format("%02X", digest[i]));
            }
            return out.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }

    private static byte[] toUtf8(char[] secret) {
        ByteBuffer encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(secret));
        byte[] bytes = Arrays.copyOfRange(encoded.array(), encoded.position(), encoded.limit());
        Arrays.fill(encoded.array(), (byte) 0);
        return bytes;
    }
}
