package com.buzzer.model;

/** Public view of a player (no token) that is broadcast to everyone. {@code photoUrl} may be null. */
public record PlayerView(String playerId, String playerName, String photoUrl) {
}
