package com.buzzer.model;

/** One line of the final standings on the display screen. Players with the same total share a rank. */
public record LeaderboardEntry(int rank, String name, int total, String photoUrl) {
}
