package com.buzzer.score;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One scoring game, as stored in Firestore (collection "games", document id = {@link #id()}).
 * A game is made of rounds, each round of questions, each question has points per player.
 *
 * @param status  {@link #IN_PROGRESS} while the scorer is scoring, {@link #FINISHED} after "Finish game"
 * @param totals  username -> total over all rounds (computed; the scorer page shows them once the game is finished)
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

    public GameRecord finish(long when) {
        List<RoundRecord> closed = rounds.stream()
                .map(r -> r.finished() ? r : RoundRecord.of(r.number(), true, r.questions()))
                .toList();
        return of(id, startedAt, when, FINISHED, players, closed);
    }

    public boolean inProgress() {
        return IN_PROGRESS.equals(status);
    }

    public int questionCount() {
        return rounds.stream().mapToInt(r -> r.questions().size()).sum();
    }

    private static Map<String, Integer> computeTotals(List<PlayerRef> players, List<RoundRecord> rounds) {
        Map<String, Integer> totals = new LinkedHashMap<>();
        for (PlayerRef p : players) totals.put(p.username(), 0);
        for (RoundRecord r : rounds) r.totals().forEach((u, pts) -> totals.merge(u, pts, Integer::sum));
        return totals;
    }
}
