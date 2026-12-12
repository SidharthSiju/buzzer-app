package com.buzzer.controller;

import com.buzzer.config.StompPrincipal;
import com.buzzer.model.KickRequest;
import com.buzzer.model.StateMessage;
import com.buzzer.score.ScoreService;
import com.buzzer.service.GameSessionService;
import com.buzzer.service.StatePublisher;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.simp.annotation.SubscribeMapping;
import org.springframework.stereotype.Controller;

import java.security.Principal;

/**
 * STOMP message handlers. Authentication already happened in StompAuthInterceptor:
 * the principal name is the player's session token, or the admin's (see StompPrincipal.isAdmin).
 * Nothing the client sends (name, id, timestamp) is trusted - it all comes from the server.
 */
@Controller
public class BuzzerController {

    private final GameSessionService sessionService;
    private final StatePublisher publisher;
    private final ScoreService scoreService;

    public BuzzerController(GameSessionService sessionService, StatePublisher publisher, ScoreService scoreService) {
        this.sessionService = sessionService;
        this.publisher = publisher;
        this.scoreService = scoreService;
    }

    /** Client subscribes to /app/state and instantly gets the current state, only for itself. */
    @SubscribeMapping("/state")
    public StateMessage currentState() {
        return sessionService.snapshot();
    }

    // ------------------------------------------------------------------ players

    @MessageMapping("/buzz")
    public void buzz(Principal principal) {
        if (principal != null && sessionService.buzz(principal.getName())) {
            publisher.publish();
        }
    }

    // -------------------------------------------------------------------- admin

    @MessageMapping("/admin/new-round")
    public void newRound(Principal principal) {
        if (!isAdmin(principal)) return;
        if (sessionService.newRound()) publisher.publish(); // ignored while the previous round is still open
    }

    @MessageMapping("/admin/lock")
    public void lock(Principal principal) {
        if (!isAdmin(principal)) return;
        // the round just played is added to the game and saved (in the background, buzzes never wait)
        scoreService.persistInBackground(() -> sessionService.lockRound() == null ? null : sessionService.currentGame());
        publisher.publish();
    }

    @MessageMapping("/admin/kick")
    public void kick(KickRequest request, Principal principal) {
        if (!isAdmin(principal) || request == null || request.playerId() == null) return;
        sessionService.kickPlayer(request.playerId());
        publisher.publish();
    }

    /** "End Game & Log Out Everyone": saves the finished game, clears all player sessions and tells every client. */
    @MessageMapping("/admin/end-game")
    public void endGame(Principal principal) {
        if (!isAdmin(principal)) return;
        scoreService.persistInBackground(sessionService::endGame);
        publisher.publish(); // sessionEnded = true -> every browser clears its token
    }

    private static boolean isAdmin(Principal principal) {
        return StompPrincipal.isAdmin(principal);
    }
}
