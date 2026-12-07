package com.tradecore.common.protocol;

import java.util.List;
import java.util.Map;

/**
 * Server to client: login result. When {@code ok}, it also carries the listed
 * symbols (in display order) and the trader's balances at login, so the client
 * can seed its portfolio. On failure only {@code reason} is set.
 */
public record LoginResponse(boolean ok, String traderId, String reason, List<String> symbols, long cashCents,
        Map<String, Long> shares) implements Message {

    public LoginResponse {
        symbols = symbols == null ? List.of() : List.copyOf(symbols);
        shares = shares == null ? Map.of() : Map.copyOf(shares);
    }

    public static LoginResponse accepted(String traderId, List<String> symbols, long cashCents,
            Map<String, Long> shares) {
        return new LoginResponse(true, traderId, null, symbols, cashCents, shares);
    }

    public static LoginResponse rejected(String reason) {
        return new LoginResponse(false, null, reason, List.of(), 0, Map.of());
    }
}
