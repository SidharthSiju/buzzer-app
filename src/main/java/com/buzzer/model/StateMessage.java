package com.buzzer.model;

import java.util.List;

/**
 * The whole game state, broadcast on /topic/state after every change.
 * Never contains any tokens or account details.
 */
public record StateMessage(boolean sessionEnded,
                           boolean roundActive,
                           List<PlayerView> players,
                           List<BuzzEntry> queue,
                           /* current question number while buzzers are open, else the last one played (0 = none yet) */
                           int round,
                           /* changes whenever rounds/scores change, so admin pages know to reload the score table */
                           int scoreVersion) {
}
