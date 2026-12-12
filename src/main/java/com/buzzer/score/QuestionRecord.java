package com.buzzer.score;

import java.util.Map;

/**
 * One question inside a round.
 *
 * @param number 1, 2, 3 ... within its round
 * @param scores username -> points for this question; players without an entry got 0
 */
public record QuestionRecord(int number, Map<String, Integer> scores) {

    public QuestionRecord {
        scores = scores == null ? Map.of() : Map.copyOf(scores);
    }
}
