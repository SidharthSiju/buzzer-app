package com.buzzer.service;

import com.buzzer.model.BuzzEntry;
import com.buzzer.model.PlayerInfo;
import com.buzzer.model.PlayerView;
import com.buzzer.model.StateMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Holds the live buzzer game in memory: who is logged in, the buzz queue and the question state.
 * Player accounts themselves live in the account store (Firestore); this class only
 * tracks which accounts are currently in the game. Scoring is separate (see ScoreService):
 * the buzzer admin and the scorer admin work independently.
 *
 * A question starts with "New question" ({@link #newRound()}) and ends with "Lock buzzers" ({@link #lockRound()})
 * or with the next "New question" (which can be pressed at any time).
 *
 * Every public method is synchronized. With a handful of players this is more than
 * fast enough and it keeps the buzz ordering simple and obviously correct.
 *
 * NOTE: because game state lives in memory, run exactly ONE instance of this app.
 */
@Service
public class GameSessionService {

    /** A logged-in player. {@code username} is the account it belongs to. */
    private record Player(String playerId, String username, String name, String token, String photoUrl) {
    }

    private record RawBuzz(String playerId, String playerName, long nanos) {
    }

    private final int maxPlayers;

    private final Map<String, Player> playersByToken = new LinkedHashMap<>();
    /** Usernames the admin removed from the current game; cleared when a new game starts. */
    private final Set<String> kickedUsernames = new HashSet<>();
    private final List<RawBuzz> queue = new ArrayList<>();
    private final Set<String> buzzedPlayerIds = new HashSet<>();
    private boolean roundActive = false;
    private boolean sessionEnded = false;
    /** How many questions have been opened in this buzzer game (shown as "Question 3" on the admin page). */
    private int questionNumber = 0;
    /** When the current question's buzzers were opened (System.nanoTime). */
    private long roundOpenedNanos = System.nanoTime();

    public GameSessionService(@Value("${game.max-players:4}") int maxPlayers) {
        this.maxPlayers = maxPlayers;
    }

    // ------------------------------------------------------------------ players

    /**
     * Puts an authenticated account into the game and returns its new session token.
     * If the same account is already logged in (e.g. on another phone), that older
     * session is signed out and the player keeps their place and buzz.
     */
    public synchronized PlayerInfo loginPlayer(String username, String displayName) {
        return loginPlayer(username, displayName, null);
    }

    /** @param photoUrl the player's profile photo (shown on the display screen), or null */
    public synchronized PlayerInfo loginPlayer(String username, String displayName, String photoUrl) {
        if (sessionEnded) {
            throw new GameException(HttpStatus.FORBIDDEN, "No game is running right now. Wait for the host to start one.");
        }
        if (kickedUsernames.contains(username)) {
            throw new GameException(HttpStatus.FORBIDDEN, "The host removed you from this game.");
        }
        Player existing = findByUsername(username);
        String playerId;
        if (existing != null) {
            playersByToken.remove(existing.token());
            playerId = existing.playerId();
        } else {
            if (playersByToken.size() >= maxPlayers) {
                throw new GameException(HttpStatus.CONFLICT, "This game is full.");
            }
            playerId = "P-" + UUID.randomUUID().toString().substring(0, 8);
        }
        String token = UUID.randomUUID().toString();
        playersByToken.put(token, new Player(playerId, username, displayName, token, photoUrl));
        return new PlayerInfo(playerId, displayName, token);
    }

    public synchronized PlayerInfo validateToken(String token) {
        Player p = token == null ? null : playersByToken.get(token);
        return p == null ? null : new PlayerInfo(p.playerId(), p.name(), p.token());
    }

    /** Player pressed "Log out". They can log in again later. */
    public synchronized boolean logoutToken(String token) {
        Player p = token == null ? null : playersByToken.remove(token);
        if (p == null) return false;
        removeFromQueue(p.playerId());
        return true;
    }

    /** Admin removed the player: signed out and blocked until the next new game. */
    public synchronized void kickPlayer(String playerId) {
        for (Player p : playersByToken.values()) {
            if (p.playerId().equals(playerId)) kickedUsernames.add(p.username());
        }
        playersByToken.values().removeIf(p -> p.playerId().equals(playerId));
        removeFromQueue(playerId);
    }

    /** Signs an account out of the game (used when the admin deletes the account). */
    public synchronized void removeUsername(String username) {
        Player p = findByUsername(username);
        if (p != null) {
            playersByToken.remove(p.token());
            removeFromQueue(p.playerId());
        }
    }

    public synchronized Set<String> onlineUsernames() {
        Set<String> result = new HashSet<>();
        playersByToken.values().forEach(p -> result.add(p.username()));
        return result;
    }

    // ------------------------------------------------------------------- rounds

    /**
     * Clears the queue and opens the buzzers for a new question. Allowed at any time: if a question
     * is still open, it simply moves on to the next one.
     * @return false if ignored (the game has ended)
     */
    public synchronized boolean newRound() {
        if (sessionEnded) return false;
        queue.clear();
        buzzedPlayerIds.clear();
        roundActive = true;
        roundOpenedNanos = System.nanoTime();
        questionNumber++;
        return true;
    }

    /** @return false if no question was open */
    public synchronized boolean lockRound() {
        if (!roundActive) return false;
        roundActive = false;
        return true;
    }

    /** @return true if the buzz was accepted and added to the queue. */
    public synchronized boolean buzz(String token) {
        long arrival = System.nanoTime();
        Player player = token == null ? null : playersByToken.get(token);
        if (player == null || !roundActive || !buzzedPlayerIds.add(player.playerId())) {
            return false;
        }
        queue.add(new RawBuzz(player.playerId(), player.name(), arrival));
        return true;
    }

    // ----------------------------------------------------------------- end game

    /** Logs everyone out; nobody can log in until the admin starts a new game. */
    public synchronized void endGame() {
        playersByToken.clear();
        kickedUsernames.clear();
        queue.clear();
        buzzedPlayerIds.clear();
        roundActive = false;
        sessionEnded = true;
    }

    /** Fresh game: nobody logged in, buzzers locked, logins open again. */
    public synchronized void newGame() {
        playersByToken.clear();
        kickedUsernames.clear();
        queue.clear();
        buzzedPlayerIds.clear();
        roundActive = false;
        sessionEnded = false;
        questionNumber = 0;
    }

    // -------------------------------------------------------------------- state

    public synchronized StateMessage snapshot() {
        List<PlayerView> players = playersByToken.values().stream()
                .map(p -> new PlayerView(p.playerId(), p.name(), p.photoUrl()))
                .toList();
        List<BuzzEntry> ranking = new ArrayList<>();
        long first = queue.isEmpty() ? 0 : queue.get(0).nanos();
        for (int i = 0; i < queue.size(); i++) {
            RawBuzz b = queue.get(i);
            double deltaMs = toMs(b.nanos() - first);
            double reactionMs = toMs(b.nanos() - roundOpenedNanos);
            ranking.add(new BuzzEntry(i + 1, b.playerId(), b.playerName(), reactionMs, deltaMs));
        }
        return new StateMessage(sessionEnded, roundActive, players, ranking, questionNumber, null);
    }

    // ------------------------------------------------------------------ helpers

    /** Nanoseconds to milliseconds, rounded to 0.1 ms. */
    private static double toMs(long nanos) {
        return Math.round(nanos / 100_000.0) / 10.0;
    }

    private Player findByUsername(String username) {
        for (Player p : playersByToken.values()) {
            if (p.username().equals(username)) return p;
        }
        return null;
    }

    private void removeFromQueue(String playerId) {
        queue.removeIf(b -> b.playerId().equals(playerId));
        buzzedPlayerIds.remove(playerId);
    }
}
