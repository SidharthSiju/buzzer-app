package com.buzzer;

import com.buzzer.account.AccountService;
import com.buzzer.auth.AdminAuth;
import com.buzzer.controller.StandingsController;
import com.buzzer.account.InMemoryAvatarStore;
import com.buzzer.account.InMemoryPlayerAccountStore;
import com.buzzer.model.GameUpdateRequest;
import com.buzzer.model.GameUpdateRequest.QuestionEdit;
import com.buzzer.model.GameUpdateRequest.RoundEdit;
import com.buzzer.model.LeaderboardEntry;
import com.buzzer.score.GameRecord;
import com.buzzer.score.GameRecordMapper;
import com.buzzer.score.InMemoryGameRecordStore;
import com.buzzer.score.ScoreService;
import com.buzzer.service.DisplayBoard;
import com.buzzer.service.GameException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ScoringTest {

    private InMemoryGameRecordStore store;
    private AccountService accounts;
    private DisplayBoard display;
    private ScoreService scores;

    @BeforeEach
    void setUp() {
        store = new InMemoryGameRecordStore();
        accounts = new AccountService(new InMemoryPlayerAccountStore(), new InMemoryAvatarStore());
        accounts.create("sara", "Sara", "secret1");
        accounts.create("omar", "Omar", "secret1");
        accounts.create("fatima", "Fatima", "secret1");
        display = new DisplayBoard();
        scores = new ScoreService(store, accounts, display);
    }

    @SafeVarargs
    private static RoundEdit round(boolean finished, Map<String, Integer>... questions) {
        List<QuestionEdit> qs = new ArrayList<>();
        for (Map<String, Integer> q : questions) qs.add(new QuestionEdit(q));
        return new RoundEdit(finished, qs);
    }

    private static GameUpdateRequest rounds(RoundEdit... rs) {
        return new GameUpdateRequest(List.of(rs));
    }

    @Test
    void startGameWithChosenPlayers() {
        GameRecord g = scores.start(List.of("sara", "OMAR"));
        assertEquals(GameRecord.IN_PROGRESS, g.status());
        assertEquals(List.of("Sara", "Omar"), g.players().stream().map(p -> p.displayName()).toList());
        assertEquals(1, g.rounds().size(), "Round 1 ready");
        assertEquals(1, g.rounds().get(0).questions().size(), "with its first question");
        assertEquals(g, store.find(g.id()).orElseThrow(), "saved straight away");

        assertThrows(GameException.class, () -> scores.start(List.of("sara")), "one game at a time");
    }

    @Test
    void startValidation() {
        assertThrows(GameException.class, () -> scores.start(List.of()));
        assertThrows(GameException.class, () -> scores.start(List.of("nobody")));
    }

    @Test
    void roundsQuestionsAndTotals() {
        scores.start(List.of("sara", "omar"));
        GameRecord g = scores.updateCurrent(rounds(
                round(true, Map.of("sara", 10), Map.of("omar", 10), Map.of("sara", 5, "omar", -5)),
                round(false, Map.of("omar", 20))));

        assertEquals(15, g.rounds().get(0).totals().get("sara"));
        assertEquals(5, g.rounds().get(0).totals().get("omar"));
        assertTrue(g.rounds().get(0).finished());
        assertFalse(g.rounds().get(1).finished());
        assertEquals(3, g.rounds().get(0).questions().get(2).number(), "questions numbered");
        assertEquals(25, g.totals().get("omar"));
        assertEquals(g, store.find(g.id()).orElseThrow(), "every change is saved");

        assertThrows(GameException.class, () -> scores.updateCurrent(rounds(round(false, Map.of("fatima", 1)))),
                "fatima isn't in this game");
        assertThrows(GameException.class, () -> scores.updateCurrent(rounds(round(false, Map.of("sara", 1_000_000)))));
    }

    @Test
    void finishingTheGameFinalisesTotalsAndShowsStandings() {
        scores.start(List.of("sara", "omar", "fatima"));
        scores.updateCurrent(rounds(
                round(true, Map.of("sara", 10, "omar", 20)),
                round(false, Map.of("fatima", 20, "sara", 10)))); // last round left open
        assertNull(display.leaderboard(), "nothing on the display while scoring");

        GameRecord done = scores.finishCurrent();
        assertEquals(GameRecord.FINISHED, done.status());
        assertNotNull(done.endedAt());
        assertTrue(done.rounds().stream().allMatch(r -> r.finished()), "open round closed");
        assertEquals(GameRecord.FINISHED, store.find(done.id()).orElseThrow().status());

        List<LeaderboardEntry> board = display.leaderboard();
        assertEquals(3, board.size());
        assertEquals(1, board.get(0).rank());
        assertEquals(20, board.get(0).total());
        assertEquals(1, board.get(1).rank(), "Sara and Omar tie on 20");
        assertEquals(1, board.get(2).rank(), "Fatima also 20: three-way tie");
        assertTrue(scores.isOnDisplay(done.id()));

        scores.setDisplay(false);
        assertNull(display.leaderboard());
        scores.setDisplay(true);
        assertNotNull(display.leaderboard());

        scores.start(List.of("sara"));
        assertNull(display.leaderboard(), "a new game clears the standings");
    }

    @Test
    void leaderboardRanks() {
        scores.start(List.of("sara", "omar", "fatima"));
        scores.updateCurrent(rounds(round(true, Map.of("sara", 30, "omar", 10, "fatima", 10))));
        GameRecord done = scores.finishCurrent();
        List<LeaderboardEntry> b = ScoreService.leaderboard(done);
        assertEquals("Sara", b.get(0).name());
        assertEquals(1, b.get(0).rank());
        assertEquals(2, b.get(1).rank());
        assertEquals(2, b.get(2).rank(), "tie for 2nd");
    }

    @Test
    void finishingAnEmptyGameDiscardsIt() {
        GameRecord g = scores.start(List.of("sara"));
        scores.updateCurrent(rounds()); // scorer removed every round
        assertNull(scores.finishCurrent());
        assertTrue(store.find(g.id()).isEmpty());
        assertNull(scores.currentGame());
        assertThrows(GameException.class, () -> scores.setDisplay(true));
    }

    @Test
    void unfinishedGameIsResumedAfterARestart() {
        GameRecord g = scores.start(List.of("sara", "omar"));
        scores.updateCurrent(rounds(round(false, Map.of("sara", 10))));

        ScoreService afterRestart = new ScoreService(store, accounts, new DisplayBoard());
        GameRecord resumed = afterRestart.currentGame();
        assertEquals(g.id(), resumed.id());
        assertEquals(10, resumed.totals().get("sara"));
    }

    @Test
    void historyEditAndDelete() {
        scores.start(List.of("sara", "omar"));
        scores.updateCurrent(rounds(round(true, Map.of("sara", 10))));
        String first = scores.finishCurrent().id();
        scores.start(List.of("omar"));

        List<GameRecord> list = scores.listGames();
        assertEquals(2, list.size());
        assertEquals(GameRecord.IN_PROGRESS, list.get(0).status(), "newest first");

        GameRecord edited = scores.updateGame(first, rounds(
                round(false, Map.of("sara", 10), Map.of("omar", 15)),
                round(false, Map.of("omar", 5))));
        assertEquals(20, edited.totals().get("omar"));
        assertTrue(edited.rounds().stream().allMatch(r -> r.finished()), "rounds of a finished game stay finished");
        assertEquals(edited, scores.getGame(first));

        assertThrows(GameException.class, () -> scores.deleteGame(scores.currentGame().id()), "can't delete the game being scored");
        scores.deleteGame(first);
        assertThrows(GameException.class, () -> scores.getGame(first));
        assertThrows(GameException.class, () -> scores.deleteGame(first));
    }

    @Test
    void deletingTheJustFinishedGameRemovesItEverywhere() {
        scores.start(List.of("sara"));
        scores.updateCurrent(rounds(round(true, Map.of("sara", 10))));
        String id = scores.finishCurrent().id();
        scores.deleteGame(id);
        assertNull(scores.currentGame());
        assertTrue(scores.listGames().isEmpty());
        assertNull(display.leaderboard(), "its standings leave the display");
    }

    @Test
    @SuppressWarnings("unchecked")
    void firestoreMappingRoundTripAndOldFormat() {
        scores.start(List.of("sara", "omar"));
        GameRecord g = scores.updateCurrent(rounds(round(true, Map.of("sara", 10), Map.of("omar", 3)), round(false)));
        Map<String, Object> m = GameRecordMapper.toMap(g);
        ((List<Map<String, Object>>) m.get("rounds")).get(0).put("number", 1L); // Firestore gives back Longs
        assertEquals(g, GameRecordMapper.fromMap(m));

        // a game saved by the previous version: scores straight on the round
        Map<String, Object> old = new java.util.HashMap<>(Map.of(
                "id", "old-1", "startedAt", 5L, "status", "finished",
                "players", List.of(Map.of("username", "sara", "displayName", "Sara")),
                "rounds", List.of(Map.of("number", 1L, "scores", Map.of("sara", 7L)))));
        GameRecord legacy = GameRecordMapper.fromMap(old);
        assertEquals(1, legacy.rounds().get(0).questions().size());
        assertEquals(7, legacy.totals().get("sara"));
    }

    @Test
    void standingsRevealOnlyForFinishedGamesAndValidTokens() {
        AdminAuth auth = new AdminAuth("Admin", "buzz-pass", "scorer", "score-pass");
        StandingsController ctl = new StandingsController(auth, scores, accounts);
        GameRecord g = scores.start(List.of("sara", "omar", "fatima"));
        scores.updateCurrent(rounds(round(true, Map.of("sara", 5, "omar", 9, "fatima", 5))));
        String display = auth.issueDisplayToken();

        GameException live = assertThrows(GameException.class, () -> ctl.standings(display, null, g.id(), null));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, live.getStatus(), "not while still being scored");

        scores.finishCurrent();
        Map<String, Object> body = ctl.standings(display, null, g.id(), null);
        @SuppressWarnings("unchecked")
        List<LeaderboardEntry> entries = (List<LeaderboardEntry>) body.get("entries");
        assertEquals(3, entries.size());
        assertEquals("Omar", entries.get(0).name());
        assertEquals(1, entries.get(0).rank());
        assertEquals(2, entries.get(1).rank(), "tied players share a rank");
        assertEquals(2, entries.get(2).rank());
        assertEquals(1, body.get("rounds"));

        String scorer = auth.login("scorer", "score-pass").token();
        assertNotNull(ctl.standings(null, scorer, g.id(), null), "the scorer's own login also works");
        String buzzer = auth.login("Admin", "buzz-pass").token();
        assertThrows(GameException.class, () -> ctl.standings(null, buzzer, g.id(), null), "buzzer admin login is not enough");
        assertThrows(GameException.class, () -> ctl.standings("nope", null, g.id(), null));
        assertThrows(GameException.class, () -> ctl.standings(display, null, "missing-game", null));
    }

    @Test
    void standingsAfterARoundCountOnlyRoundsUpToIt() {
        AdminAuth auth = new AdminAuth("Admin", "buzz-pass", "scorer", "score-pass");
        StandingsController ctl = new StandingsController(auth, scores, accounts);
        GameRecord g = scores.start(List.of("sara", "omar"));
        String display = auth.issueDisplayToken();
        scores.updateCurrent(rounds(round(true, Map.of("sara", 10, "omar", 2)), round(false, Map.of("sara", 0, "omar", 30))));

        Map<String, Object> after1 = ctl.standings(display, null, g.id(), 1);
        @SuppressWarnings("unchecked")
        List<LeaderboardEntry> e1 = (List<LeaderboardEntry>) after1.get("entries");
        assertEquals("Sara", e1.get(0).name(), "round 2 points don't count yet");
        assertEquals(10, e1.get(0).total());
        assertEquals(false, after1.get("final"));
        assertEquals(1, after1.get("afterRound"));
        assertEquals(1, after1.get("rounds"));

        GameException open = assertThrows(GameException.class, () -> ctl.standings(display, null, g.id(), 2));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, open.getStatus(), "round 2 is still open");
        assertThrows(GameException.class, () -> ctl.standings(display, null, g.id(), 3), "no round 3");
        assertThrows(GameException.class, () -> ctl.standings(display, null, g.id(), 0));

        scores.finishCurrent();
        Map<String, Object> fin = ctl.standings(display, null, g.id(), null);
        @SuppressWarnings("unchecked")
        List<LeaderboardEntry> ef = (List<LeaderboardEntry>) fin.get("entries");
        assertEquals("Omar", ef.get(0).name(), "final standings count every round");
        assertEquals(true, fin.get("final"));
    }

    @Test
    void standingsStatusTellsEitherAdminWhatCanBeShown() {
        AdminAuth auth = new AdminAuth("Admin", "buzz-pass", "scorer", "score-pass");
        StandingsController ctl = new StandingsController(auth, scores, accounts);
        String buzzer = auth.login("Admin", "buzz-pass").token();
        assertTrue(ctl.status(buzzer).isEmpty(), "no scoring game yet");
        assertThrows(GameException.class, () -> ctl.status(null));
        assertThrows(GameException.class, () -> ctl.status(auth.issueDisplayToken()), "display links can't ask");

        GameRecord g = scores.start(List.of("sara", "omar"));
        Map<String, Object> s0 = ctl.status(buzzer);
        assertEquals(g.id(), s0.get("gameId"));
        assertEquals(0, s0.get("afterRound"), "no round finished yet");
        assertEquals(false, s0.get("final"));

        scores.updateCurrent(rounds(round(true, Map.of("sara", 1, "omar", 2)), round(true, Map.of("sara", 3, "omar", 0)),
                round(false, Map.of("sara", 0, "omar", 0))));
        assertEquals(2, ctl.status(buzzer).get("afterRound"));

        scores.finishCurrent();
        String scorer = auth.login("scorer", "score-pass").token();
        assertEquals(true, ctl.status(scorer).get("final"));
    }
}
