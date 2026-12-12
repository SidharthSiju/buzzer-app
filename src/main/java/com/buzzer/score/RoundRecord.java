package com.buzzer.score;

import java.util.List;
import java.util.Map;

/**
 * One round (= one question): from "New question" to "Lock buzzers".
 *
 * @param number    1, 2, 3 ... in play order
 * @param startedAt epoch millis when the buzzers opened (null for a round added by hand on the scores screen)
 * @param endedAt   epoch millis when the buzzers were locked (null for a round added by hand)
 * @param buzzes    who buzzed, in order (empty for a round added by hand)
 * @param scores    username -> points given this round; players without an entry got 0
 */
public record RoundRecord(int number, Long startedAt, Long endedAt, List<BuzzRef> buzzes, Map<String, Integer> scores) {

    public RoundRecord {
        buzzes = buzzes == null ? List.of() : List.copyOf(buzzes);
        scores = scores == null ? Map.of() : Map.copyOf(scores);
    }

    public RoundRecord withNumber(int n) {
        return new RoundRecord(n, startedAt, endedAt, buzzes, scores);
    }

    public RoundRecord withScores(Map<String, Integer> newScores) {
        return new RoundRecord(number, startedAt, endedAt, buzzes, newScores);
    }

    public boolean scored() {
        return !scores.isEmpty();
    }
}
