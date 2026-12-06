package com.buzzer.model;

/**
 * One row of the buzz ranking.
 *
 * @param reactionMs time from "New question" (buzzers opened) to this buzz, in milliseconds
 * @param deltaMs    gap to the first buzzer, in milliseconds (0 for the first)
 */
public record BuzzEntry(int rank, String playerId, String playerName, double reactionMs, double deltaMs) {
}
