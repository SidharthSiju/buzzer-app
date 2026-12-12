package com.buzzer.model;

import java.util.List;
import java.util.Map;

/**
 * The scorer's edits: the full list of rounds, each with its questions and points.
 * Rounds and questions are renumbered 1, 2, 3 ... in the order sent.
 */
public record GameUpdateRequest(List<RoundEdit> rounds) {

    public record RoundEdit(Boolean finished, List<QuestionEdit> questions) {
    }

    /** {@code scores}: username -> points for this question. */
    public record QuestionEdit(Map<String, Integer> scores) {
    }
}
