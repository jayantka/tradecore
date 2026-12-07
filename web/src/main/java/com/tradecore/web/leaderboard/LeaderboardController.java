package com.tradecore.web.leaderboard;

import com.tradecore.web.leaderboard.LeaderboardService.Entry;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Traders ranked by trading P&amp;L. */
@RestController
public class LeaderboardController {

    private final LeaderboardService leaderboard;

    public LeaderboardController(LeaderboardService leaderboard) {
        this.leaderboard = leaderboard;
    }

    @GetMapping("/api/leaderboard")
    public List<Entry> leaderboard(@RequestParam(name = "limit", defaultValue = "20") int limit) {
        return leaderboard.leaderboard(limit);
    }
}
