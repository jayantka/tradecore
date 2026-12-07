package com.tradecore.web.leaderboard;

import com.tradecore.web.market.MarketService;
import com.tradecore.web.market.TradeStore;
import com.tradecore.web.market.TradeStore.AccountRow;
import com.tradecore.web.market.TradeStore.FlowRow;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * Ranks every trader who has traded, bots and people alike, by trading P&amp;L.
 *
 * <p>P&amp;L is worked out from the trades table alone: cash received from
 * sales minus cash paid for buys, plus the net shares bought valued at the
 * last price. That is what the trader made by trading, whatever balances they
 * started with. Equity is the account's cash plus its shares at the last price.
 */
@Service
public class LeaderboardService {

    /** One row of the leaderboard. Money in cents. */
    public record Entry(int rank, String traderId, long pnlCents, long equityCents, long trades) {
    }

    private final TradeStore store;
    private final MarketService market;

    public LeaderboardService(TradeStore store, MarketService market) {
        this.store = store;
        this.market = market;
    }

    public List<Entry> leaderboard(int limit) {
        Map<String, Long> prices = market.lastPrices();
        Map<String, Tally> tallies = new HashMap<>();
        for (FlowRow buy : store.buys()) {
            tallies.computeIfAbsent(buy.traderId(), k -> new Tally()).add(buy, prices, +1);
        }
        for (FlowRow sell : store.sells()) {
            tallies.computeIfAbsent(sell.traderId(), k -> new Tally()).add(sell, prices, -1);
        }
        Map<String, Long> equity = new HashMap<>();
        for (AccountRow account : store.accounts()) {
            long value = account.cashCents();
            for (Map.Entry<String, Long> holding : account.shares().entrySet()) {
                value += holding.getValue() * prices.getOrDefault(holding.getKey(), 0L);
            }
            equity.put(account.traderId(), value);
        }

        List<Map.Entry<String, Tally>> ranked = new ArrayList<>(tallies.entrySet());
        ranked.sort(Comparator.comparingLong((Map.Entry<String, Tally> e) -> e.getValue().pnlCents).reversed()
                .thenComparing(Map.Entry::getKey));
        List<Entry> entries = new ArrayList<>();
        for (Map.Entry<String, Tally> e : ranked.subList(0, Math.min(Math.clamp(limit, 1, 1_000), ranked.size()))) {
            entries.add(new Entry(entries.size() + 1, e.getKey(), e.getValue().pnlCents,
                    equity.getOrDefault(e.getKey(), 0L), e.getValue().trades));
        }
        return entries;
    }

    /** Running P&amp;L for one trader: -notional for buys, +notional for sells, net shares at the last price. */
    private static final class Tally {
        long pnlCents;
        long trades;

        void add(FlowRow flow, Map<String, Long> prices, int sign) {
            long last = prices.getOrDefault(flow.symbol(), 0L);
            pnlCents += sign * (flow.quantity() * last - flow.notionalCents());
            trades += flow.trades();
        }
    }
}
