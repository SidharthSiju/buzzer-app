package com.buzzer.controller;

import com.buzzer.account.AccountService;
import com.buzzer.auth.AdminAuth;
import com.buzzer.model.AccountView;
import com.buzzer.model.DisplayRequest;
import com.buzzer.model.GameUpdateRequest;
import com.buzzer.model.StartGameRequest;
import com.buzzer.score.GameRecord;
import com.buzzer.score.ScoreService;
import com.buzzer.service.GameException;
import com.buzzer.service.GameSessionService;
import com.buzzer.service.StatePublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Scoring (scorer admin only, X-Admin-Token header).
 *
 *  GET    /api/scorer/players         player accounts to pick from when starting a game (read-only)
 *  GET    /api/scorer/game            the scorer's current game: {game: ... or null, onDisplay: bool}
 *  POST   /api/scorer/game            start a game {players: [usernames]}
 *  PUT    /api/scorer/game            save rounds/questions/points {rounds: [...]}
 *  POST   /api/scorer/game/finish     finish the game: totals are final, standings go on the display
 *  POST   /api/scorer/display         show / hide the standings on the display {show: bool}
 *  GET    /api/scorer/games           all games, newest first
 *  GET    /api/scorer/games/{id}      one game
 *  PUT    /api/scorer/games/{id}      edit a game {rounds: [...]}
 *  DELETE /api/scorer/games/{id}      delete a finished game
 */
@RestController
@RequestMapping("/api/scorer")
public class ScoresController {

    private static final String HEADER = "X-Admin-Token";

    private final AdminAuth adminAuth;
    private final ScoreService scores;
    private final StatePublisher publisher;
    private final AccountService accounts;
    private final GameSessionService sessionService;

    public ScoresController(AdminAuth adminAuth, ScoreService scores, StatePublisher publisher,
                            AccountService accounts, GameSessionService sessionService) {
        this.adminAuth = adminAuth;
        this.scores = scores;
        this.publisher = publisher;
        this.accounts = accounts;
        this.sessionService = sessionService;
    }

    /** The players to pick from when starting a game. Read-only: only the buzzer admin manages accounts. */
    @GetMapping("/players")
    public List<AccountView> players(@RequestHeader(value = HEADER, required = false) String token) {
        requireScorer(token);
        Set<String> online = sessionService.onlineUsernames();
        return accounts.list().stream()
                .map(a -> new AccountView(a.username(), a.displayName(), online.contains(a.username()), a.photoUrl()))
                .toList();
    }

    @GetMapping("/game")
    public Map<String, Object> currentGame(@RequestHeader(value = HEADER, required = false) String token) {
        requireScorer(token);
        return gameResponse(scores.currentGame());
    }

    @PostMapping("/game")
    public Map<String, Object> start(@RequestHeader(value = HEADER, required = false) String token,
                                     @RequestBody StartGameRequest request) {
        requireScorer(token);
        GameRecord game = scores.start(request == null ? null : request.players());
        publisher.publish(); // any standings from the previous game leave the display
        return gameResponse(game);
    }

    @PutMapping("/game")
    public Map<String, Object> update(@RequestHeader(value = HEADER, required = false) String token,
                                      @RequestBody GameUpdateRequest request) {
        requireScorer(token);
        GameRecord game = scores.updateCurrent(request);
        if (scores.isOnDisplay(game.id())) publisher.publish();
        return gameResponse(game);
    }

    @PostMapping("/game/finish")
    public Map<String, Object> finish(@RequestHeader(value = HEADER, required = false) String token) {
        requireScorer(token);
        GameRecord game = scores.finishCurrent();
        publisher.publish(); // final standings appear on the display screen
        return gameResponse(game);
    }

    @PostMapping("/display")
    public Map<String, Object> display(@RequestHeader(value = HEADER, required = false) String token,
                                       @RequestBody DisplayRequest request) {
        requireScorer(token);
        scores.setDisplay(request != null && request.show());
        publisher.publish();
        return gameResponse(scores.currentGame());
    }

    @GetMapping("/games")
    public List<GameRecord> games(@RequestHeader(value = HEADER, required = false) String token) {
        requireScorer(token);
        return scores.listGames();
    }

    @GetMapping("/games/{id}")
    public GameRecord game(@RequestHeader(value = HEADER, required = false) String token, @PathVariable String id) {
        requireScorer(token);
        return scores.getGame(id);
    }

    @PutMapping("/games/{id}")
    public GameRecord updateGame(@RequestHeader(value = HEADER, required = false) String token,
                                 @PathVariable String id,
                                 @RequestBody GameUpdateRequest request) {
        requireScorer(token);
        GameRecord game = scores.updateGame(id, request);
        if (scores.isOnDisplay(id)) publisher.publish();
        return game;
    }

    @DeleteMapping("/games/{id}")
    public Map<String, String> deleteGame(@RequestHeader(value = HEADER, required = false) String token,
                                          @PathVariable String id) {
        requireScorer(token);
        scores.deleteGame(id);
        publisher.publish(); // in case its standings were on the display
        return Map.of("status", "ok");
    }

    private Map<String, Object> gameResponse(GameRecord game) {
        Map<String, Object> body = new HashMap<>(); // HashMap: allows game = null
        body.put("game", game);
        body.put("onDisplay", game != null && scores.isOnDisplay(game.id()));
        return body;
    }

    private void requireScorer(String token) {
        AdminAuth.Role role = adminAuth.roleOf(token);
        if (role == null) throw new GameException(HttpStatus.UNAUTHORIZED, "Admin login required.");
        if (role != AdminAuth.Role.SCORER) throw new GameException(HttpStatus.FORBIDDEN, "Only the scorer admin can do this.");
    }
}
