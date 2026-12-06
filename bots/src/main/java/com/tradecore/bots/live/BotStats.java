package com.tradecore.bots.live;

/** Snapshot of one live bot for tables and the leaderboard. Money in cents. */
public record BotStats(String botId, String strategy, String symbol, long position, long trades,
        long equityCents, long pnlCents, long rejects) {
}
