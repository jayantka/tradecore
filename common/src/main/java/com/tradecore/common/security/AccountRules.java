package com.tradecore.common.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The rules for new accounts, shared by the server (which enforces them) and
 * the sign-in window (which shows them as a checklist while the trader types),
 * so both always agree.
 */
public final class AccountRules {

    public static final int MIN_PASSWORD_LENGTH = 8;
    public static final int MIN_USERNAME_LENGTH = 3;
    public static final int MAX_USERNAME_LENGTH = 20;

    /** One rule a password must meet, with the wording the trader sees. */
    public enum PasswordRule {
        LENGTH("At least " + MIN_PASSWORD_LENGTH + " characters"),
        LETTER("A letter"),
        DIGIT_OR_SYMBOL("A number or symbol"),
        NOT_USERNAME("Does not contain your username");

        private final String description;

        PasswordRule(String description) {
            this.description = description;
        }

        public String description() {
            return description;
        }
    }

    private static final Pattern NEW_USERNAME = Pattern.compile("[A-Za-z][A-Za-z0-9._-]*");

    private AccountRules() {
    }

    /** True if {@code password} meets {@code rule} for an account called {@code username}. */
    public static boolean meets(PasswordRule rule, String username, char[] password) {
        return switch (rule) {
            case LENGTH -> password.length >= MIN_PASSWORD_LENGTH;
            case LETTER -> any(password, true);
            case DIGIT_OR_SYMBOL -> any(password, false);
            case NOT_USERNAME -> username == null || username.isBlank()
                    || !new String(password).toLowerCase(Locale.ROOT).contains(username.strip().toLowerCase(Locale.ROOT));
        };
    }

    /** The rules {@code password} does not meet yet; empty means it is acceptable. */
    public static List<PasswordRule> unmet(String username, char[] password) {
        List<PasswordRule> unmet = new ArrayList<>();
        for (PasswordRule rule : PasswordRule.values()) {
            if (!meets(rule, username, password)) {
                unmet.add(rule);
            }
        }
        return unmet;
    }

    /** Why {@code username} cannot be used for a new account, or null if it can. */
    public static String usernameProblem(String username) {
        String name = username == null ? "" : username.strip();
        if (name.length() < MIN_USERNAME_LENGTH || name.length() > MAX_USERNAME_LENGTH) {
            return "Usernames are " + MIN_USERNAME_LENGTH + " to " + MAX_USERNAME_LENGTH + " characters long.";
        }
        if (!NEW_USERNAME.matcher(name).matches()) {
            return "Usernames start with a letter and use only letters, numbers, '.', '_' or '-'.";
        }
        return null;
    }

    private static boolean any(char[] password, boolean letters) {
        for (char c : password) {
            if (Character.isLetter(c) == letters && !Character.isWhitespace(c)) {
                return true;
            }
        }
        return false;
    }
}
