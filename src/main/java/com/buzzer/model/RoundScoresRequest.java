package com.buzzer.model;

import java.util.Map;

/** Points for one round: username -> points. */
public record RoundScoresRequest(Map<String, Integer> scores) {
}
