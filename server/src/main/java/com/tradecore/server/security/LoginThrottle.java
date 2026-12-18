package com.tradecore.server.security;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Slows password guessing: after {@link #MAX_FAILURES} wrong passwords in a
 * row, a username is locked for {@link #LOCKOUT_MILLIS}. A correct login
 * clears the count.
 */
public final class LoginThrottle {

    public static final int MAX_FAILURES = 5;
    public static final long LOCKOUT_MILLIS = 60_000;

    private record State(int failures, long lockedUntil) {
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final LongSupplier clock;

    public LoginThrottle() {
        this(System::currentTimeMillis);
    }

    LoginThrottle(LongSupplier clock) {
        this.clock = clock;
    }

    public boolean isLocked(String username) {
        State state = states.get(username);
        return state != null && clock.getAsLong() < state.lockedUntil();
    }

    /** Whole seconds until a locked username may try again, rounded up; 0 when not locked. */
    public long secondsLeft(String username) {
        State state = states.get(username);
        long left = state == null ? 0 : state.lockedUntil() - clock.getAsLong();
        return left <= 0 ? 0 : (left + 999) / 1000;
    }

    /** Wrong passwords left before a lockout. */
    public int attemptsLeft(String username) {
        State state = states.get(username);
        return MAX_FAILURES - (state == null || state.lockedUntil() != 0 ? 0 : state.failures());
    }

    public void recordFailure(String username) {
        long now = clock.getAsLong();
        states.compute(username, (name, state) -> {
            // After a lockout (expired or not) counting starts again from zero.
            int failures = (state == null || state.lockedUntil() != 0 ? 0 : state.failures()) + 1;
            return failures >= MAX_FAILURES ? new State(0, now + LOCKOUT_MILLIS) : new State(failures, 0);
        });
    }

    public void recordSuccess(String username) {
        states.remove(username);
    }
}
