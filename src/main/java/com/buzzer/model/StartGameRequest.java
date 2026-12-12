package com.buzzer.model;

import java.util.List;

/** Starts a scoring game with these players (usernames of player accounts). */
public record StartGameRequest(List<String> players) {
}
