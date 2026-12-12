package com.buzzer.model;

import java.util.List;
import java.util.Map;

/**
 * Edits from the scores screen: the full list of rounds in their new order.
 * A round with a {@code number} that exists keeps its buzz information; a round with
 * {@code number == null} is a round added by hand. Rounds left out are deleted.
 */
public record GameUpdateRequest(List<RoundEdit> rounds) {

    public record RoundEdit(Integer number, Map<String, Integer> scores) {
    }
}
