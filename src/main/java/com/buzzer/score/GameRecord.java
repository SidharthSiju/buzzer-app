package com.buzzer.score;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything about one game, as stored in Firestore (collection "games", document id = {@link #id()}).
 *
 * @param status  {@link #IN_PROGRESS} while the game runs, {@link #FINISHED} after "End game"
 * @param totals  username -> total points over all rounds (computed, stored too so the list is cheap)
 */
public record GameRecord(String id,
                         long startedAt,
                         Long endedAt,
                         String status,
                         List<PlayerRef> players,
                         List<RoundRecord> rounds,
                         Map<String, Integer> totals) {

    public static final String IN_PROGRESS = "in_progress";
    public static final String FINISHED = "finished";

    public GameRecord {
        players = players == null ? List.of() : List.copyOf(players);
        rounds = rounds == null ? List.of() : List.copyOf(rounds);
        totals = computeTotals(players, rounds); // never trust a stored/sent total
    }

    /** Builds a record; totals are always recomputed from the rounds. */
    public static GameRecord of(String id, long startedAt, Long endedAt, String status,
                                List<PlayerRef> players, List<RoundRecord> rounds) {
        return new GameRecord(id, startedAt, endedAt, status, players, rounds, null);
    }

    public GameRecord withRounds(List<RoundRecord> newRounds) {
        return of(id, startedAt, endedAt, status, players, newRounds);
    }

    public boolean inProgress() {
        return IN_PROGRESS.equals(status);
    }

    private static Map<String, Integer> computeTotals(List<PlayerRef> players, List<RoundRecord> rounds) {
        Map<String, Integer> totals = new LinkedHashMap<>();
        for (PlayerRef p : players) totals.put(p.username(), 0);
        for (RoundRecord r : rounds) {
            r.scores().forEach((user, pts) -> totals.merge(user, pts == null ? 0 : pts, Integer::sum));
        }
        return totals;
    }
}
