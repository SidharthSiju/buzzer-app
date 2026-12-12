package com.buzzer;

import com.buzzer.model.GameUpdateRequest;
import com.buzzer.model.PlayerInfo;
import com.buzzer.score.GameRecord;
import com.buzzer.score.GameRecordMapper;
import com.buzzer.score.InMemoryGameRecordStore;
import com.buzzer.score.RoundRecord;
import com.buzzer.score.ScoreService;
import com.buzzer.service.GameException;
import com.buzzer.service.GameSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RoundsAndScoresTest {

    private GameSessionService svc;
    private InMemoryGameRecordStore store;
    private ScoreService scores;
    private PlayerInfo sara;
    private PlayerInfo omar;

    @BeforeEach
    void setUp() {
        svc = new GameSessionService(4);
        store = new InMemoryGameRecordStore();
        scores = new ScoreService(store, svc);
        sara = svc.loginPlayer("sara", "Sara");
        omar = svc.loginPlayer("omar", "Omar");
    }

    /** One full question: open, buzzes in the given order, lock (saved like the real lock button). */
    private RoundRecord playRound(PlayerInfo... buzzers) {
        assertTrue(svc.newRound());
        for (PlayerInfo p : buzzers) svc.buzz(p.playerToken());
        RoundRecord[] locked = new RoundRecord[1];
        scores.persistAndWait(() -> {
            locked[0] = svc.lockRound();
            return svc.currentGame();
        });
        return locked[0];
    }

    @Test
    void newQuestionOnlyAfterLock() {
        assertTrue(svc.newRound());
        assertFalse(svc.newRound(), "can't start a new round while one is open");
        assertEquals(1, svc.snapshot().round());
        assertNotNull(svc.lockRound());
        assertNull(svc.lockRound(), "locking twice does nothing");
        assertTrue(svc.newRound());
        assertEquals(2, svc.snapshot().round());
    }

    @Test
    void lockRecordsTheRoundWithBuzzOrder() {
        RoundRecord r = playRound(omar, sara);
        assertEquals(1, r.number());
        assertEquals(2, r.buzzes().size());
        assertEquals("omar", r.buzzes().get(0).username());
        assertEquals(1, r.buzzes().get(0).rank());
        assertEquals("sara", r.buzzes().get(1).username());
        assertNotNull(r.startedAt());
        assertNotNull(r.endedAt());
        assertFalse(r.scored());

        GameRecord saved = store.find(svc.currentGameId()).orElseThrow();
        assertEquals(GameRecord.IN_PROGRESS, saved.status());
        assertEquals(1, saved.rounds().size(), "saved after every round");
    }

    @Test
    void scoresAndTotals() {
        playRound(omar);
        playRound(sara, omar);
        scores.setLiveRoundScores(1, Map.of("omar", 10));
        GameRecord g = scores.setLiveRoundScores(2, Map.of("sara", 10, "omar", -5));

        assertEquals(5, g.totals().get("omar"));
        assertEquals(10, g.totals().get("sara"));
        assertEquals(g, store.find(g.id()).orElseThrow(), "score changes are saved");
        assertThrows(GameException.class, () -> scores.setLiveRoundScores(3, Map.of("sara", 1)), "no round 3");
        assertThrows(GameException.class, () -> scores.setLiveRoundScores(1, Map.of("nobody", 1)), "not a player");
        assertThrows(GameException.class, () -> scores.setLiveRoundScores(1, Map.of("sara", 1_000_000)), "too big");
    }

    @Test
    void endGameSavesFinishedGameAndNewGameStartsFresh() {
        playRound(sara);
        scores.setLiveRoundScores(1, Map.of("sara", 10));
        String id = svc.currentGameId();

        svc.newRound(); // left open: ending the game locks it so it still counts
        svc.buzz(omar.playerToken());
        GameRecord finished = scores.persistAndWait(svc::endGame);

        assertEquals(GameRecord.FINISHED, finished.status());
        assertNotNull(finished.endedAt());
        assertEquals(2, finished.rounds().size());
        assertEquals(GameRecord.FINISHED, store.find(id).orElseThrow().status());
        assertNull(svc.endGame(), "already ended");

        svc.newGame();
        assertNotEquals(id, svc.currentGameId());
        assertTrue(svc.currentGame().rounds().isEmpty());
    }

    @Test
    void endingAGameWithNoRoundsSavesNothing() {
        assertNull(scores.persistAndWait(svc::endGame));
        assertTrue(store.list().isEmpty());
    }

    @Test
    void editingAFinishedGame() {
        playRound(sara);
        playRound(omar);
        scores.setLiveRoundScores(1, Map.of("sara", 10));
        scores.persistAndWait(svc::endGame);
        String id = svc.currentGameId();
        svc.newGame(); // the edited game is no longer the live one

        // keep round 2 (re-scored), drop round 1, add a bonus round by hand
        GameRecord edited = scores.updateGame(id, new GameUpdateRequest(Arrays.asList(
                new GameUpdateRequest.RoundEdit(2, Map.of("omar", 20)),
                new GameUpdateRequest.RoundEdit(null, Map.of("sara", 5)))));

        assertEquals(2, edited.rounds().size());
        assertEquals(1, edited.rounds().get(0).number(), "renumbered");
        assertEquals("omar", edited.rounds().get(0).buzzes().get(0).username(), "buzz info kept");
        assertTrue(edited.rounds().get(1).buzzes().isEmpty(), "manual round");
        assertEquals(20, edited.totals().get("omar"));
        assertEquals(5, edited.totals().get("sara"));
        assertEquals(edited, scores.getGame(id));
    }

    @Test
    void editingTheLiveGameUpdatesItToo() {
        playRound(sara);
        String id = svc.currentGameId();
        scores.updateGame(id, new GameUpdateRequest(List.of(new GameUpdateRequest.RoundEdit(1, Map.of("sara", 7)))));
        assertEquals(7, svc.currentGame().totals().get("sara"));
        assertThrows(GameException.class, () -> scores.deleteGame(id), "can't delete a running game");
    }

    @Test
    void deleteAndList() {
        playRound(sara);
        scores.persistAndWait(svc::endGame);
        String first = svc.currentGameId();
        svc.newGame();
        svc.loginPlayer("sara", "Sara");
        playRound();

        List<GameRecord> list = scores.listGames();
        assertEquals(2, list.size());
        assertEquals(svc.currentGameId(), list.get(0).id(), "live game first");

        scores.deleteGame(first);
        assertEquals(1, scores.listGames().size());
        assertThrows(GameException.class, () -> scores.deleteGame(first));
    }

    @Test
    void deletingTheJustFinishedGameRemovesItEverywhere() {
        // End game, then delete it on the scores screen before pressing "Start a new game"
        playRound(sara);
        scores.setLiveRoundScores(1, Map.of("sara", 10));
        scores.persistAndWait(svc::endGame);
        String id = svc.currentGameId();

        scores.deleteGame(id);

        assertTrue(store.find(id).isEmpty(), "gone from the store");
        assertTrue(scores.listGames().stream().noneMatch(g -> g.id().equals(id)), "gone from the list");
        assertThrows(GameException.class, () -> scores.getGame(id), "can't be opened any more");
        assertTrue(svc.currentGame().rounds().isEmpty(), "admin page's score table is cleared");
        assertTrue(scores.liveGame().rounds().isEmpty(), "and the admin page can still load it (no error)");
        assertTrue(svc.snapshot().sessionEnded(), "still waiting for 'Start a new game'");
    }

    @Test
    void firestoreMappingRoundTrip() {
        playRound(omar, sara);
        scores.setLiveRoundScores(1, Map.of("omar", 10, "sara", 3));
        GameRecord g = svc.currentGame();
        Map<String, Object> m = GameRecordMapper.toMap(g);
        // Firestore hands numbers back as Long / Double: simulate that
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rounds = (List<Map<String, Object>>) m.get("rounds");
        rounds.get(0).put("number", 1L);
        assertEquals(g, GameRecordMapper.fromMap(m));
    }
}
