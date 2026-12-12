package com.buzzer.score;

/** One buzz in a round: who, in what position, and how long after the question opened. */
public record BuzzRef(String username, String displayName, int rank, double reactionMs) {
}
