package com.buzzer.score;

import com.buzzer.account.AccountService;
import com.buzzer.account.FirestorePlayerAccountStore.FirestoreAccessException;
import com.buzzer.account.PlayerAccount;
import com.buzzer.model.GameUpdateRequest;
import com.buzzer.model.LeaderboardEntry;
import com.buzzer.service.DisplayBoard;
import com.buzzer.service.GameException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The scorer's games. Completely separate from the buzzers: the only link is the player accounts.
 *
 * A scoring game is made of rounds, each round of questions, each question has points per player.
 * The scorer starts a game with the players taking part, enters points question by question,
 * finishes each round, and finally finishes the game: then the totals are final, the game is
 * saved as finished and the standings can be shown on the display screen.
 *
 * Every change is saved to the store (Firestore) straight away, so nothing is lost if the server
 * restarts; an unfinished game is picked up again from the store after a restart. All store calls run
 * one at a time, in order, on a single background thread, so an older copy can never overwrite a newer one.
 */
@Service
public class ScoreService {

    private static final Logger log = LoggerFactory.getLogger(ScoreService.class);
    private static final long STORE_TIMEOUT_SECONDS = 20;
    private static final int MAX_POINTS = 100_000;
    private static final int MAX_ROUNDS = 50;
    private static final int MAX_QUESTIONS_PER_ROUND = 200;
    private static final DateTimeFormatter ID_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);

    private final GameRecordStore store;
    private final AccountService accounts;
    private final DisplayBoard display;
    private final ExecutorService saver = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "score-saver");
        t.setDaemon(true);
        return t;
    });

    /** The scorer's current game: in progress, or the one just finished (until a new one starts). */
    private GameRecord current;
    private boolean resumeChecked = false;
    /** Id of the game whose standings are on the display screen, or null. */
    private String displayedGameId;

    public ScoreService(GameRecordStore store, AccountService accounts, DisplayBoard display) {
        this.store = store;
        this.accounts = accounts;
        this.display = display;
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        saver.shutdown();
        saver.awaitTermination(10, TimeUnit.SECONDS); // let pending saves finish on a normal shutdown
    }

    // ------------------------------------------------------------- current game

    /** The scorer's current game, or null if none (after a restart, an unfinished game is resumed). */
    public synchronized GameRecord currentGame() {
        resumeIfNeeded();
        return current;
    }

    /** Starts a scoring game with Round 1 and its first question ready. */
    public GameRecord start(List<String> usernames) {
        Future<?> save;
        GameRecord game;
        synchronized (this) {
            resumeIfNeeded();
            if (current != null && current.inProgress()) {
                throw new GameException(HttpStatus.CONFLICT, "A game is already in progress. Finish it first.");
            }
            List<PlayerRef> players = resolvePlayers(usernames);
            String id = LocalDateTime.now(ZoneId.systemDefault()).format(ID_FORMAT)
                    + "-" + UUID.randomUUID().toString().substring(0, 4);
            RoundRecord first = RoundRecord.of(1, false, List.of(new QuestionRecord(1, Map.of())));
            game = GameRecord.of(id, System.currentTimeMillis(), null, GameRecord.IN_PROGRESS, players, List.of(first));
            current = game;
            hideDisplay();
            save = submitSave(game);
        }
        waitFor(save);
        return game;
    }

    /** Applies the scorer's edits to the current game (rounds, questions, points, round finished flags). */
    public GameRecord updateCurrent(GameUpdateRequest request) {
        Future<?> save;
        GameRecord game;
        synchronized (this) {
            resumeIfNeeded();
            if (current == null) throw new GameException(HttpStatus.NOT_FOUND, "No game is being scored. Start one first.");
            game = current.withRounds(applyEdits(current, request));
            current = game;
            refreshDisplay(game);
            save = submitSave(game);
        }
        waitFor(save);
        return game;
    }

    /**
     * Finishes the current game: every round is closed, the totals are final, the game is saved as
     * finished and its standings go on the display screen. A game without a single question is
     * thrown away instead.
     *
     * @return the finished game, or null if it was empty and discarded
     */
    public GameRecord finishCurrent() {
        Future<?> save;
        GameRecord game;
        synchronized (this) {
            resumeIfNeeded();
            if (current == null || !current.inProgress()) {
                throw new GameException(HttpStatus.CONFLICT, "No game is in progress.");
            }
            if (current.questionCount() == 0) {
                String id = current.id();
                current = null;
                save = saver.submit(() -> store.delete(id));
                game = null;
            } else {
                game = current.finish(System.currentTimeMillis());
                current = game;
                display.show(leaderboard(game, accounts.photoUrls()));
                displayedGameId = game.id();
                save = submitSave(game);
            }
        }
        waitFor(save);
        return game;
    }

    /** Shows or hides the finished game's standings on the display screen. */
    public synchronized void setDisplay(boolean show) {
        resumeIfNeeded();
        if (!show) {
            hideDisplay();
            return;
        }
        if (current == null || current.inProgress()) {
            throw new GameException(HttpStatus.CONFLICT, "Finish the game first: the standings are shown once it's over.");
        }
        display.show(leaderboard(current, accounts.photoUrls()));
        displayedGameId = current.id();
    }

    public synchronized boolean isOnDisplay(String gameId) {
        return gameId != null && gameId.equals(displayedGameId);
    }

    public static List<LeaderboardEntry> leaderboard(GameRecord game) {
        return leaderboard(game, Map.of());
    }

    /**
     * Final standings, best first; equal totals share a rank (1, 2, 2, 4).
     * @param photos username -> profile photo URL (players without a photo are left out)
     */
    public static List<LeaderboardEntry> leaderboard(GameRecord game, Map<String, String> photos) {
        List<PlayerRef> sorted = new ArrayList<>(game.players());
        sorted.sort(Comparator.comparingInt((PlayerRef p) -> game.totals().getOrDefault(p.username(), 0)).reversed());
        List<LeaderboardEntry> board = new ArrayList<>();
        int rank = 0;
        Integer previous = null;
        for (int i = 0; i < sorted.size(); i++) {
            int total = game.totals().getOrDefault(sorted.get(i).username(), 0);
            if (previous == null || total != previous) rank = i + 1;
            previous = total;
            board.add(new LeaderboardEntry(rank, sorted.get(i).displayName(), total, photos.get(sorted.get(i).username())));
        }
        return board;
    }

    // ------------------------------------------------------------ score history

    public List<GameRecord> listGames() {
        List<GameRecord> games = new ArrayList<>(inQueue(store::list));
        GameRecord cur = currentGame();
        if (cur != null) { // the current game always shows its newest state
            games.removeIf(g -> g.id().equals(cur.id()));
            games.add(0, cur);
            games.sort(Comparator.comparingLong(GameRecord::startedAt).reversed());
        }
        return games;
    }

    public GameRecord getGame(String id) {
        GameRecord cur = currentGame();
        if (cur != null && cur.id().equals(id)) return cur;
        return inQueue(() -> store.find(id)).orElseThrow(() -> new GameException(HttpStatus.NOT_FOUND, "Game not found."));
    }

    /** Edits a game from the history screen (the current one included). */
    public GameRecord updateGame(String id, GameUpdateRequest request) {
        GameRecord cur = currentGame();
        if (cur != null && cur.id().equals(id)) return updateCurrent(request);
        GameRecord saved = inQueue(() -> store.find(id))
                .orElseThrow(() -> new GameException(HttpStatus.NOT_FOUND, "Game not found."));
        GameRecord updated = saved.withRounds(applyEdits(saved, request));
        Future<?> save;
        synchronized (this) {
            save = submitSave(updated);
        }
        waitFor(save);
        return updated;
    }

    public void deleteGame(String id) {
        synchronized (this) {
            resumeIfNeeded();
            if (current != null && current.id().equals(id)) {
                if (current.inProgress()) {
                    throw new GameException(HttpStatus.CONFLICT, "This game is still being scored. Finish it on the scorer page first.");
                }
                current = null;
            }
            if (id.equals(displayedGameId)) hideDisplay();
        }
        if (!inQueue(() -> store.delete(id))) {
            throw new GameException(HttpStatus.NOT_FOUND, "Game not found.");
        }
    }

    // ------------------------------------------------------------------ helpers

    private void resumeIfNeeded() {
        if (resumeChecked) return;
        resumeChecked = true;
        try {
            current = inQueue(store::list).stream().filter(GameRecord::inProgress).findFirst().orElse(null);
            if (current != null) log.info("Resuming unfinished scoring game {}", current.id());
        } catch (RuntimeException e) {
            resumeChecked = false; // try again next time (e.g. Firestore was briefly unreachable)
            throw e;
        }
    }

    private void hideDisplay() {
        display.hide();
        displayedGameId = null;
    }

    /** Keeps the standings on the display in step when a displayed game is edited. */
    private void refreshDisplay(GameRecord game) {
        if (game.id().equals(displayedGameId) && !game.inProgress()) display.show(leaderboard(game, accounts.photoUrls()));
    }

    private List<PlayerRef> resolvePlayers(List<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            throw new GameException(HttpStatus.BAD_REQUEST, "Pick at least one player.");
        }
        Map<String, PlayerAccount> byName = new HashMap<>();
        for (PlayerAccount a : accounts.list()) byName.put(a.username(), a);
        List<PlayerRef> players = new ArrayList<>();
        for (String raw : new LinkedHashSet<>(usernames)) {
            PlayerAccount a = byName.get(AccountService.normalizeUsername(raw));
            if (a == null) throw new GameException(HttpStatus.BAD_REQUEST, "\"" + raw + "\" isn't a player account.");
            players.add(new PlayerRef(a.username(), a.displayName()));
        }
        return players;
    }

    static List<RoundRecord> applyEdits(GameRecord game, GameUpdateRequest request) {
        if (request == null || request.rounds() == null) {
            throw new GameException(HttpStatus.BAD_REQUEST, "Nothing to save.");
        }
        if (request.rounds().size() > MAX_ROUNDS) {
            throw new GameException(HttpStatus.BAD_REQUEST, "A game can have at most " + MAX_ROUNDS + " rounds.");
        }
        Set<String> players = new HashSet<>();
        game.players().forEach(p -> players.add(p.username()));
        boolean finishedGame = !game.inProgress();

        List<RoundRecord> rounds = new ArrayList<>();
        for (GameUpdateRequest.RoundEdit r : request.rounds()) {
            List<GameUpdateRequest.QuestionEdit> qs = r.questions() == null ? List.of() : r.questions();
            if (qs.size() > MAX_QUESTIONS_PER_ROUND) {
                throw new GameException(HttpStatus.BAD_REQUEST, "A round can have at most " + MAX_QUESTIONS_PER_ROUND + " questions.");
            }
            List<QuestionRecord> questions = new ArrayList<>();
            for (GameUpdateRequest.QuestionEdit q : qs) {
                questions.add(new QuestionRecord(questions.size() + 1, validateScores(q == null ? null : q.scores(), players)));
            }
            // in a finished game every round stays finished
            boolean finished = finishedGame || Boolean.TRUE.equals(r.finished());
            rounds.add(RoundRecord.of(rounds.size() + 1, finished, questions));
        }
        return rounds;
    }

    static Map<String, Integer> validateScores(Map<String, Integer> scores, Set<String> players) {
        Map<String, Integer> clean = new LinkedHashMap<>();
        if (scores == null) return clean;
        scores.forEach((user, pts) -> {
            if (!players.contains(user)) {
                throw new GameException(HttpStatus.BAD_REQUEST, "\"" + user + "\" isn't playing in this game.");
            }
            int value = pts == null ? 0 : pts;
            if (Math.abs(value) > MAX_POINTS) {
                throw new GameException(HttpStatus.BAD_REQUEST, "Points must be between -" + MAX_POINTS + " and " + MAX_POINTS + ".");
            }
            clean.put(user, value);
        });
        return clean;
    }

    private Future<?> submitSave(GameRecord record) {
        return saver.submit(() -> {
            try {
                store.save(record);
            } catch (RuntimeException e) {
                log.error("Could not save game {} to the score store", record.id(), e);
                throw e;
            }
        });
    }

    /** Runs a store call on the saver thread and waits, so it happens after any pending save. */
    private <T> T inQueue(Callable<T> call) {
        return waitFor(saver.submit(call));
    }

    private static <T> T waitFor(Future<T> f) {
        try {
            return f.get(STORE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FirestoreAccessException(e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof GameException ge) throw ge;
            if (cause instanceof FirestoreAccessException fe) throw fe;
            throw new FirestoreAccessException(cause != null ? cause : e);
        } catch (TimeoutException e) {
            throw new FirestoreAccessException(e);
        }
    }
}
