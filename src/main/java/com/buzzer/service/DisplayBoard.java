package com.buzzer.service;

import com.buzzer.model.LeaderboardEntry;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * What the display screen shows besides the buzzers: the final standings of the scoring game the
 * scorer just finished, until the scorer hides them or starts a new scoring game.
 */
@Component
public class DisplayBoard {

    private volatile List<LeaderboardEntry> leaderboard = null;

    public List<LeaderboardEntry> leaderboard() {
        return leaderboard;
    }

    public void show(List<LeaderboardEntry> board) {
        leaderboard = board == null ? null : List.copyOf(board);
    }

    public void hide() {
        leaderboard = null;
    }
}
