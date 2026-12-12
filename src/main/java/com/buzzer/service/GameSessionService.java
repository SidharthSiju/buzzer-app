package com.buzzer.service;

import com.buzzer.model.BuzzEntry;
import com.buzzer.model.PlayerInfo;
import com.buzzer.model.PlayerView;
import com.buzzer.model.StateMessage;
import com.buzzer.score.BuzzRef;
import com.buzzer.score.GameRecord;
import com.buzzer.score.PlayerRef;
import com.buzzer.score.RoundRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Holds the live game in memory: who is logged in, the buzz queue, the round state,
 * and the rounds played so far with their scores (the {@link GameRecord} that gets saved
 * to Firestore). Player accounts themselves live in the account store.
 *
 * A round runs from "New question" ({@link #newRound()}) to "Lock buzzers" ({@link #lockRound()});
 * a new question can only start once the previous round has been locked.
 *
 * Every public method is synchronized. With a handful of players this is more than
 * fast enough and it keeps the buzz ordering simple and obviously correct.
 *
 * NOTE: because game state lives in memory, run exactly ONE instance of this app.
 */
@Service
public class GameSessionService {

    /** A logged-in player. {@code username} is the account it belongs to. */
    private record Player(String playerId, String username, String name, String token) {
    }

    private record RawBuzz(String playerId, String username, String playerName, long nanos) {
    }

    private static final DateTimeFormatter GAME_ID_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);
    private static final int MAX_POINTS = 100_000;

    private final int maxPlayers;

    private final Map<String, Player> playersByToken = new LinkedHashMap<>();
    /** Usernames the admin removed from the current game; cleared when a new game starts. */
    private final Set<String> kickedUsernames = new HashSet<>();
    private final List<RawBuzz> queue = new ArrayList<>();
    private final Set<String> buzzedPlayerIds = new HashSet<>();
    private boolean roundActive = false;
    private boolean sessionEnded = false;
    /** When the current question's buzzers were opened (System.nanoTime). */
    private long roundOpenedNanos = System.nanoTime();
    /** ...and the same moment as wall-clock time, for the saved record. */
    private long roundOpenedAt = System.currentTimeMillis();

    // the game record: id, everyone who played, finished rounds with their scores
    private String gameId;
    private long gameStartedAt;
    private Long gameEndedAt;
    private final Map<String, String> gamePlayers = new LinkedHashMap<>(); // username -> display name
    private final List<RoundRecord> rounds = new ArrayList<>();
    /** Bumped whenever rounds or scores change, so admin pages know to refresh their score table. */
    private int scoreVersion = 0;

    public GameSessionService(@Value("${game.max-players:4}") int maxPlayers) {
        this.maxPlayers = maxPlayers;
        startNewRecord();
    }

    // ------------------------------------------------------------------ players

    /**
     * Puts an authenticated account into the game and returns its new session token.
     * If the same account is already logged in (e.g. on another phone), that older
     * session is signed out and the player keeps their place and buzz.
     */
    public synchronized PlayerInfo loginPlayer(String username, String displayName) {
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
        playersByToken.put(token, new Player(playerId, username, displayName, token));
        gamePlayers.put(username, displayName);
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
     * Starts the next round: clears the queue and opens the buzzers for a new question.
     * @return false if ignored (game ended, or the current round hasn't been locked yet)
     */
    public synchronized boolean newRound() {
        if (sessionEnded || roundActive) return false;
        queue.clear();
        buzzedPlayerIds.clear();
        roundActive = true;
        roundOpenedNanos = System.nanoTime();
        roundOpenedAt = System.currentTimeMillis();
        return true;
    }

    /**
     * Ends the current round and adds it (with who buzzed, in order) to the game record.
     * @return the finished round, or null if no round was open
     */
    public synchronized RoundRecord lockRound() {
        if (!roundActive) return null;
        roundActive = false;
        List<BuzzRef> buzzes = new ArrayList<>();
        for (int i = 0; i < queue.size(); i++) {
            RawBuzz b = queue.get(i);
            buzzes.add(new BuzzRef(b.username(), b.playerName(), i + 1, toMs(b.nanos() - roundOpenedNanos)));
        }
        RoundRecord round = new RoundRecord(rounds.size() + 1, roundOpenedAt, System.currentTimeMillis(), buzzes, Map.of());
        rounds.add(round);
        scoreVersion++;
        return round;
    }

    // ------------------------------------------------------------------- scores

    public synchronized String currentGameId() {
        return gameId;
    }

    /** The live game as it would be saved now. */
    public synchronized GameRecord currentGame() {
        return buildRecord(sessionEnded ? GameRecord.FINISHED : GameRecord.IN_PROGRESS, gameEndedAt);
    }

    /**
     * Forgets the just-finished game after it was deleted on the scores screen, so it doesn't
     * linger in memory (and on the admin page) until "Start a new game".
     * @return true if that game was the one held in memory
     */
    public synchronized boolean discardFinishedGame(String id) {
        if (!sessionEnded || !gameId.equals(id)) return false;
        startNewRecord();
        return true;
    }

    /** Sets the points for one round of the live game. Players left out get 0. */
    public synchronized GameRecord setRoundScores(int roundNumber, Map<String, Integer> scores) {
        if (roundNumber < 1 || roundNumber > rounds.size()) {
            throw new GameException(HttpStatus.NOT_FOUND, "Round " + roundNumber + " doesn't exist.");
        }
        Map<String, Integer> clean = validateScores(scores, gamePlayers.keySet());
        rounds.set(roundNumber - 1, rounds.get(roundNumber - 1).withScores(clean));
        scoreVersion++;
        return currentGame();
    }

    /** Replaces all rounds of the live game (edits made on the scores screen). */
    public synchronized GameRecord replaceRounds(List<RoundRecord> newRounds) {
        rounds.clear();
        for (RoundRecord r : newRounds) {
            rounds.add(r.withNumber(rounds.size() + 1).withScores(validateScores(r.scores(), gamePlayers.keySet())));
        }
        scoreVersion++;
        return currentGame();
    }

    /** Checks that every score is for a player of this game and within a sane range. */
    public static Map<String, Integer> validateScores(Map<String, Integer> scores, Set<String> players) {
        Map<String, Integer> clean = new LinkedHashMap<>();
        if (scores == null) return clean;
        scores.forEach((user, pts) -> {
            if (!players.contains(user)) {
                throw new GameException(HttpStatus.BAD_REQUEST, "\"" + user + "\" didn't play in this game.");
            }
            int value = pts == null ? 0 : pts;
            if (Math.abs(value) > MAX_POINTS) {
                throw new GameException(HttpStatus.BAD_REQUEST, "Scores must be between -" + MAX_POINTS + " and " + MAX_POINTS + ".");
            }
            clean.put(user, value);
        });
        return clean;
    }

    /** @return true if the buzz was accepted and added to the queue. */
    public synchronized boolean buzz(String token) {
        long arrival = System.nanoTime();
        Player player = token == null ? null : playersByToken.get(token);
        if (player == null || !roundActive || !buzzedPlayerIds.add(player.playerId())) {
            return false;
        }
        queue.add(new RawBuzz(player.playerId(), player.username(), player.name(), arrival));
        return true;
    }

    // ----------------------------------------------------------------- end game

    /**
     * Logs everyone out; nobody can log in until the admin starts a new game.
     * A round that is still open is locked first so it counts.
     *
     * @return the finished game to save, or null if nothing was played (no rounds) or it had already ended
     */
    public synchronized GameRecord endGame() {
        if (sessionEnded) return null;
        lockRound();
        gameEndedAt = System.currentTimeMillis();
        GameRecord finished = rounds.isEmpty() ? null : buildRecord(GameRecord.FINISHED, gameEndedAt);
        playersByToken.clear();
        kickedUsernames.clear();
        queue.clear();
        buzzedPlayerIds.clear();
        roundActive = false;
        sessionEnded = true;
        return finished;
    }

    /** Fresh game: nobody logged in, buzzers locked, logins open again. */
    public synchronized void newGame() {
        playersByToken.clear();
        kickedUsernames.clear();
        queue.clear();
        buzzedPlayerIds.clear();
        roundActive = false;
        sessionEnded = false;
        startNewRecord();
    }

    // -------------------------------------------------------------------- state

    public synchronized StateMessage snapshot() {
        List<PlayerView> players = playersByToken.values().stream()
                .map(p -> new PlayerView(p.playerId(), p.name()))
                .toList();
        List<BuzzEntry> ranking = new ArrayList<>();
        long first = queue.isEmpty() ? 0 : queue.get(0).nanos();
        for (int i = 0; i < queue.size(); i++) {
            RawBuzz b = queue.get(i);
            double deltaMs = toMs(b.nanos() - first);
            double reactionMs = toMs(b.nanos() - roundOpenedNanos);
            ranking.add(new BuzzEntry(i + 1, b.playerId(), b.playerName(), reactionMs, deltaMs));
        }
        int roundNumber = roundActive ? rounds.size() + 1 : rounds.size();
        return new StateMessage(sessionEnded, roundActive, players, ranking, roundNumber, scoreVersion);
    }

    // ------------------------------------------------------------------ helpers

    private void startNewRecord() {
        gameStartedAt = System.currentTimeMillis();
        gameEndedAt = null;
        gameId = LocalDateTime.now(ZoneId.systemDefault()).format(GAME_ID_FORMAT)
                + "-" + UUID.randomUUID().toString().substring(0, 4);
        gamePlayers.clear();
        rounds.clear();
        scoreVersion++;
    }

    private GameRecord buildRecord(String status, Long endedAt) {
        List<PlayerRef> players = new ArrayList<>();
        gamePlayers.forEach((u, n) -> players.add(new PlayerRef(u, n)));
        return GameRecord.of(gameId, gameStartedAt, endedAt, status, players, rounds);
    }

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
