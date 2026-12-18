package com.tradecore.common.protocol;

import java.util.List;
import java.util.Map;

/**
 * Server to client: login result. When {@code ok}, it also carries the listed
 * symbols (in display order) and the trader's balances at login, so the client
 * can seed its portfolio. {@code newAccount} is true when this login created
 * the account, so the client can welcome a first-time trader. On failure only
 * {@code reason} is set.
 */
public record LoginResponse(boolean ok, String traderId, String reason, List<String> symbols, long cashCents,
        Map<String, Long> shares, boolean newAccount) implements Message {

    public LoginResponse {
        symbols = symbols == null ? List.of() : List.copyOf(symbols);
        shares = shares == null ? Map.of() : Map.copyOf(shares);
    }

    public static LoginResponse accepted(String traderId, List<String> symbols, long cashCents,
            Map<String, Long> shares) {
        return accepted(traderId, symbols, cashCents, shares, false);
    }

    public static LoginResponse accepted(String traderId, List<String> symbols, long cashCents,
            Map<String, Long> shares, boolean newAccount) {
        return new LoginResponse(true, traderId, null, symbols, cashCents, shares, newAccount);
    }

    public static LoginResponse rejected(String reason) {
        return new LoginResponse(false, null, reason, List.of(), 0, Map.of(), false);
    }
}
