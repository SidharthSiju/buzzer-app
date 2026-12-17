package com.buzzer.controller;

import com.buzzer.account.AccountService;
import com.buzzer.auth.AdminAuth;
import com.buzzer.score.GameRecord;
import com.buzzer.score.ScoreService;
import com.buzzer.service.GameException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

/**
 * Standings for the reveal screen (standings.html), which the scorer opens after a round or after the game.
 *
 *  GET /api/standings/{gameId}                 final standings (finished games only)
 *  GET /api/standings/{gameId}?afterRound=N    totals over rounds 1..N; round N must be finished (the game may still be on)
 *
 *  -> {gameId, startedAt, endedAt, rounds, final, afterRound, entries: [{rank, name, total, photoUrl}]}
 *
 *  GET /api/standings/status                   which standings can be shown now (either admin's login):
 *  -> {gameId, final, afterRound}  for the scorer's current game (afterRound = latest finished round, 0 if none),
 *     or {} when the scorer has no game
 *
 * Read-only. Allowed with a display token (X-Display-Token, so the page can run on another device
 * like the display screen) or with the scorer's admin login (X-Admin-Token).
 */
@RestController
@RequestMapping("/api/standings")
public class StandingsController {

    private final AdminAuth adminAuth;
    private final ScoreService scores;
    private final AccountService accounts;

    public StandingsController(AdminAuth adminAuth, ScoreService scores, AccountService accounts) {
        this.adminAuth = adminAuth;
        this.scores = scores;
        this.accounts = accounts;
    }

    @GetMapping("/status")
    public Map<String, Object> status(@RequestHeader(value = "X-Admin-Token", required = false) String adminToken) {
        if (!adminAuth.isValid(adminToken)) throw new GameException(HttpStatus.UNAUTHORIZED, "Admin login required.");
        Map<String, Object> body = new HashMap<>();
        GameRecord game = scores.currentGame();
        if (game == null) return body;
        int lastFinished = 0;
        for (int i = 0; i < game.rounds().size(); i++) {
            if (game.rounds().get(i).finished()) lastFinished = i + 1;
        }
        body.put("gameId", game.id());
        body.put("final", !game.inProgress());
        body.put("afterRound", lastFinished);
        return body;
    }

    @GetMapping("/{id}")
    public Map<String, Object> standings(@RequestHeader(value = "X-Display-Token", required = false) String displayToken,
                                         @RequestHeader(value = "X-Admin-Token", required = false) String adminToken,
                                         @PathVariable String id,
                                         @RequestParam(value = "afterRound", required = false) Integer afterRound) {
        boolean allowed = adminAuth.isValidDisplay(displayToken)
                || adminAuth.roleOf(adminToken) == AdminAuth.Role.SCORER;
        if (!allowed) throw new GameException(HttpStatus.UNAUTHORIZED, "This standings link has expired. Open it again from the scorer page.");

        GameRecord game = scores.getGame(id);
        GameRecord counted = game;
        if (afterRound == null) {
            if (game.inProgress()) {
                throw new GameException(HttpStatus.CONFLICT, "This game is still being scored. Finish it on the scorer page first.");
            }
        } else {
            if (afterRound < 1 || afterRound > game.rounds().size()) {
                throw new GameException(HttpStatus.NOT_FOUND, "This game has no round " + afterRound + ".");
            }
            if (!game.rounds().get(afterRound - 1).finished()) {
                throw new GameException(HttpStatus.CONFLICT, "Round " + afterRound + " isn't finished yet. Finish it on the scorer page first.");
            }
            counted = game.withRounds(game.rounds().subList(0, afterRound));
        }
        Map<String, Object> body = new HashMap<>();
        body.put("gameId", game.id());
        body.put("startedAt", game.startedAt());
        body.put("endedAt", game.endedAt() == null ? System.currentTimeMillis() : game.endedAt());
        body.put("rounds", counted.rounds().size());
        body.put("final", afterRound == null);
        body.put("afterRound", afterRound);
        body.put("entries", ScoreService.leaderboard(counted, accounts.photoUrls()));
        return body;
    }
}
