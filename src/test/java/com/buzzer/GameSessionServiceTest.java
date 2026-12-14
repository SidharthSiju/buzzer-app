package com.buzzer;

import com.buzzer.model.PlayerInfo;
import com.buzzer.model.StateMessage;
import com.buzzer.service.GameException;
import com.buzzer.service.GameSessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GameSessionServiceTest {

    private GameSessionService svc;

    @BeforeEach
    void setUp() {
        svc = new GameSessionService(3);
    }

    @Test
    void loginGivesTokenAndShowsPlayer() {
        PlayerInfo p = svc.loginPlayer("sara", "Sara");
        assertEquals("Sara", p.playerName());
        assertNotNull(svc.validateToken(p.playerToken()));
        assertEquals(1, svc.snapshot().players().size());
        assertTrue(svc.onlineUsernames().contains("sara"));
    }

    @Test
    void sameAccountLoggingInAgainReplacesOldSessionButKeepsPlace() {
        PlayerInfo first = svc.loginPlayer("sara", "Sara");
        svc.newRound();
        assertTrue(svc.buzz(first.playerToken()));

        PlayerInfo second = svc.loginPlayer("sara", "Sara");
        assertNull(svc.validateToken(first.playerToken()), "old device signed out");
        assertNotNull(svc.validateToken(second.playerToken()));
        assertEquals(first.playerId(), second.playerId());
        assertEquals(1, svc.snapshot().players().size());
        assertEquals(1, svc.snapshot().queue().size(), "buzz kept");
        assertFalse(svc.buzz(second.playerToken()), "still only one buzz per round");
    }

    @Test
    void gameFullOnlyCountsDifferentAccounts() {
        svc.loginPlayer("a", "A");
        svc.loginPlayer("b", "B");
        svc.loginPlayer("c", "C");
        assertThrows(GameException.class, () -> svc.loginPlayer("d", "D"));
        assertNotNull(svc.loginPlayer("a", "A"), "re-login of an existing player is fine");
    }

    @Test
    void buzzRankingOnlyOncePerRoundAndOnlyWhenOpen() {
        PlayerInfo a = svc.loginPlayer("a", "A");
        PlayerInfo b = svc.loginPlayer("b", "B");

        assertFalse(svc.buzz(a.playerToken()), "round not open yet");
        svc.newRound();
        assertTrue(svc.buzz(b.playerToken()));
        assertTrue(svc.buzz(a.playerToken()));
        assertFalse(svc.buzz(a.playerToken()), "second buzz ignored");

        StateMessage s = svc.snapshot();
        assertEquals("B", s.queue().get(0).playerName());
        assertEquals(1, s.queue().get(0).rank());
        assertEquals(0.0, s.queue().get(0).deltaMs());
        assertEquals("A", s.queue().get(1).playerName());

        svc.lockRound();
        svc.newRound();
        assertTrue(svc.snapshot().queue().isEmpty());
        assertTrue(svc.buzz(a.playerToken()), "can buzz again next round");
    }

    @Test
    void newQuestionCanBePressedWhileAQuestionIsOpen() {
        PlayerInfo a = svc.loginPlayer("a", "A");
        assertTrue(svc.newRound());
        assertTrue(svc.buzz(a.playerToken()));
        assertTrue(svc.newRound(), "no need to lock first");
        assertTrue(svc.snapshot().roundActive());
        assertTrue(svc.snapshot().queue().isEmpty(), "fresh buzz order");
        assertEquals(2, svc.snapshot().round(), "question counter moves on");
        assertTrue(svc.buzz(a.playerToken()), "can buzz on the new question");
        svc.endGame();
        assertFalse(svc.newRound(), "but not after the game has ended");
    }

    @Test
    void reactionTimeIsMeasuredFromTheQuestionOpening() throws InterruptedException {
        PlayerInfo a = svc.loginPlayer("a", "A");
        PlayerInfo b = svc.loginPlayer("b", "B");
        svc.newRound();
        Thread.sleep(30);
        svc.buzz(a.playerToken());
        Thread.sleep(20);
        svc.buzz(b.playerToken());

        StateMessage s = svc.snapshot();
        double first = s.queue().get(0).reactionMs();
        double second = s.queue().get(1).reactionMs();
        assertTrue(first >= 30, "first reaction " + first);
        assertTrue(second >= first + 20, "second reaction " + second);
        // each value is rounded to 0.1 ms on its own, so the gap may differ from (second - first) by one step
        double gap = s.queue().get(1).deltaMs();
        assertTrue(Math.abs(gap - (second - first)) <= 0.11, "gap " + gap + " = difference of reactions");
    }

    @Test
    void endGameLogsEveryoneOutAndBlocksLoginUntilNewGame() {
        PlayerInfo a = svc.loginPlayer("a", "A");
        svc.newRound();
        svc.endGame();

        assertNull(svc.validateToken(a.playerToken()));
        assertFalse(svc.buzz(a.playerToken()));
        assertThrows(GameException.class, () -> svc.loginPlayer("a", "A"));
        assertTrue(svc.snapshot().sessionEnded());

        svc.newGame();
        assertFalse(svc.snapshot().sessionEnded());
        assertNotNull(svc.loginPlayer("a", "A"));
    }

    @Test
    void kickRemovesPlayerAndBlocksThemUntilNewGame() {
        PlayerInfo a = svc.loginPlayer("a", "A");
        svc.newRound();
        svc.buzz(a.playerToken());
        svc.kickPlayer(a.playerId());
        assertNull(svc.validateToken(a.playerToken()));
        assertTrue(svc.snapshot().queue().isEmpty());
        assertTrue(svc.snapshot().players().isEmpty());
        assertThrows(GameException.class, () -> svc.loginPlayer("a", "A"));

        svc.newGame();
        assertNotNull(svc.loginPlayer("a", "A"));
    }

    @Test
    void logoutAndAccountRemoval() {
        PlayerInfo a = svc.loginPlayer("a", "A");
        PlayerInfo b = svc.loginPlayer("b", "B");
        assertTrue(svc.logoutToken(a.playerToken()));
        assertFalse(svc.logoutToken(a.playerToken()));
        assertNotNull(svc.loginPlayer("a", "A"), "logout is not a kick");

        svc.removeUsername("b");
        assertNull(svc.validateToken(b.playerToken()));
    }
}
