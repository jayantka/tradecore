package com.tradecore.server.security;

import com.tradecore.common.security.CredentialCipher;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The exchange's own RSA key pair. Clients encrypt passwords with its public
 * key, and remember its fingerprint so they notice if a different machine
 * answers at the same address.
 *
 * <p>The pair is made once and kept in two files next to the database:
 * {@code NAME} (the private key, readable only by its owner where the file
 * system allows) and {@code NAME.pub}. Keeping it means the fingerprint
 * traders see stays the same across restarts. Delete both files to make a new
 * pair; clients will then warn that the server's identity changed.
 */
public final class ServerIdentity {

    private static final Logger LOG = LoggerFactory.getLogger(ServerIdentity.class);

    private ServerIdentity() {
    }

    public static KeyPair loadOrCreate(Path privateKeyFile) throws IOException {
        Path publicKeyFile = privateKeyFile.resolveSibling(privateKeyFile.getFileName() + ".pub");
        try {
            if (Files.exists(privateKeyFile) && Files.exists(publicKeyFile)) {
                KeyFactory rsa = KeyFactory.getInstance("RSA");
                PrivateKey privateKey = rsa.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(privateKeyFile)));
                PublicKey publicKey = rsa.generatePublic(new X509EncodedKeySpec(Files.readAllBytes(publicKeyFile)));
                LOG.info("Server key fingerprint {}", CredentialCipher.fingerprint(publicKey.getEncoded()));
                return new KeyPair(publicKey, privateKey);
            }
        } catch (GeneralSecurityException e) {
            throw new IOException("could not read the server key from " + privateKeyFile + ": " + e.getMessage(), e);
        }
        KeyPair pair = CredentialCipher.newServerKeyPair();
        Path dir = privateKeyFile.toAbsolutePath().getParent();
        if (dir != null) {
            Files.createDirectories(dir);
        }
        Files.write(privateKeyFile, pair.getPrivate().getEncoded());
        try {
            Files.setPosixFilePermissions(privateKeyFile, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException e) {
            // Windows: no POSIX permissions; the file stays with the user's default access.
        }
        Files.write(publicKeyFile, pair.getPublic().getEncoded());
        LOG.info("Created server key {}; fingerprint {}", privateKeyFile,
                CredentialCipher.fingerprint(pair.getPublic().getEncoded()));
        return pair;
    }
}
