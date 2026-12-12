package com.buzzer.score;

/** A player who took part in a game (username is the stable key, displayName as it was at the time). */
public record PlayerRef(String username, String displayName) {
}
