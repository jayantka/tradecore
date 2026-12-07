package com.tradecore.server.db;

/**
 * One row of {@code traders}. The trader id is also the login name.
 * Salt, hash and public key are null until the trader sets them.
 */
public record TraderRecord(
        String traderId,
        byte[] passwordSalt,
        byte[] passwordHash,
        byte[] publicKey,
        long cashCents,
        long createdMillis) {

    public TraderRecord withPublicKey(byte[] key) {
        return new TraderRecord(traderId, passwordSalt, passwordHash, key, cashCents, createdMillis);
    }
}
