package com.buzzer.model;

import java.util.List;

/**
 * The whole game state, broadcast on /topic/state after every change.
 * Never contains any tokens or account details.
 *
 * @param round       buzzer question number: the open one, or the last one played (0 = none yet)
 * @param leaderboard final standings of the scoring game the scorer just finished, while the scorer
 *                    shows them on the display screen; null otherwise
 */
public record StateMessage(boolean sessionEnded,
                           boolean roundActive,
                           List<PlayerView> players,
                           List<BuzzEntry> queue,
                           int round,
                           List<LeaderboardEntry> leaderboard) {

    public StateMessage withLeaderboard(List<LeaderboardEntry> board) {
        return new StateMessage(sessionEnded, roundActive, players, queue, round, board);
    }
}
