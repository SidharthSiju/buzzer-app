package com.buzzer.controller;

import com.buzzer.auth.AdminAuth;
import com.buzzer.model.GameUpdateRequest;
import com.buzzer.model.RoundScoresRequest;
import com.buzzer.score.GameRecord;
import com.buzzer.score.ScoreService;
import com.buzzer.service.GameException;
import com.buzzer.service.StatePublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Scores (admin only, X-Admin-Token header).
 *
 *  GET    /api/admin/game                          the live game with its rounds and scores
 *  PUT    /api/admin/game/rounds/{n}/scores        set the points for round n of the live game
 *  GET    /api/admin/games                         all saved games, newest first (the live one included)
 *  GET    /api/admin/games/{id}                    one game
 *  PUT    /api/admin/games/{id}                    edit a game's rounds and scores
 *  DELETE /api/admin/games/{id}                    delete a finished game
 */
@RestController
@RequestMapping("/api/admin")
public class ScoresController {

    private static final String HEADER = "X-Admin-Token";

    private final AdminAuth adminAuth;
    private final ScoreService scores;
    private final StatePublisher publisher;

    public ScoresController(AdminAuth adminAuth, ScoreService scores, StatePublisher publisher) {
        this.adminAuth = adminAuth;
        this.scores = scores;
        this.publisher = publisher;
    }

    @GetMapping("/game")
    public GameRecord liveGame(@RequestHeader(value = HEADER, required = false) String token) {
        requireAdmin(token);
        return scores.liveGame();
    }

    @PutMapping("/game/rounds/{number}/scores")
    public GameRecord setRoundScores(@RequestHeader(value = HEADER, required = false) String token,
                                     @PathVariable int number,
                                     @RequestBody RoundScoresRequest request) {
        requireAdmin(token);
        GameRecord game = scores.setLiveRoundScores(number, request == null ? null : request.scores());
        publisher.publish(); // other admin pages see the new scoreVersion and refresh
        return game;
    }

    @GetMapping("/games")
    public List<GameRecord> games(@RequestHeader(value = HEADER, required = false) String token) {
        requireAdmin(token);
        return scores.listGames();
    }

    @GetMapping("/games/{id}")
    public GameRecord game(@RequestHeader(value = HEADER, required = false) String token, @PathVariable String id) {
        requireAdmin(token);
        return scores.getGame(id);
    }

    @PutMapping("/games/{id}")
    public GameRecord updateGame(@RequestHeader(value = HEADER, required = false) String token,
                                 @PathVariable String id,
                                 @RequestBody GameUpdateRequest request) {
        requireAdmin(token);
        GameRecord game = scores.updateGame(id, request);
        publisher.publish();
        return game;
    }

    @DeleteMapping("/games/{id}")
    public Map<String, String> deleteGame(@RequestHeader(value = HEADER, required = false) String token,
                                          @PathVariable String id) {
        requireAdmin(token);
        scores.deleteGame(id);
        publisher.publish(); // admin pages reload their score table (it may have shown this game)
        return Map.of("status", "ok");
    }

    private void requireAdmin(String token) {
        if (!adminAuth.isValid(token)) {
            throw new GameException(HttpStatus.UNAUTHORIZED, "Admin login required.");
        }
    }
}
