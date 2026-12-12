package com.buzzer.service;

import com.buzzer.model.StateMessage;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/** Builds the state every page sees (buzzer game + final standings on display) and broadcasts it. */
@Component
public class StatePublisher {

    private final SimpMessagingTemplate messaging;
    private final GameSessionService sessionService;
    private final DisplayBoard displayBoard;

    public StatePublisher(SimpMessagingTemplate messaging, GameSessionService sessionService, DisplayBoard displayBoard) {
        this.messaging = messaging;
        this.sessionService = sessionService;
        this.displayBoard = displayBoard;
    }

    public StateMessage current() {
        return sessionService.snapshot().withLeaderboard(displayBoard.leaderboard());
    }

    public void publish() {
        messaging.convertAndSend("/topic/state", current());
    }
}
