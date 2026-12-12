package com.buzzer.score;

import com.buzzer.account.FirestorePlayerAccountStore.FirestoreAccessException;
import com.buzzer.model.GameUpdateRequest;
import com.buzzer.service.GameException;
import com.buzzer.service.GameSessionService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Saves games to the store (Firestore) and handles score edits.
 *
 * The live game is saved after every round, every score change and at "End game", so the
 * scores survive even if the server restarts in the middle of a competition.
 *
 * All saves run one at a time, in order, on a single background thread: the WebSocket thread
 * (which also handles buzzes) never waits for Firestore, and an older copy of a game can never
 * overwrite a newer one.
 */
@Service
public class ScoreService {

    private static final Logger log = LoggerFactory.getLogger(ScoreService.class);
    private static final long SAVE_TIMEOUT_SECONDS = 20;

    private final GameRecordStore store;
    private final GameSessionService session;
    private final ExecutorService saver = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "score-saver");
        t.setDaemon(true);
        return t;
    });

    public ScoreService(GameRecordStore store, GameSessionService session) {
        this.store = store;
        this.session = session;
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        saver.shutdown();
        saver.awaitTermination(10, TimeUnit.SECONDS); // let pending saves finish on a normal shutdown
    }

    // ------------------------------------------------------------ live game

    /**
     * Runs {@code change} (which updates the live game and returns the record to save) and queues
     * the save. Making the change and queueing happen together under one lock keeps saves in order.
     *
     * @return the saved record (null if there was nothing to save) and the pending save
     */
    public synchronized Pending persist(Supplier<GameRecord> change) {
        GameRecord record = change.get();
        if (record == null) return new Pending(null, null);
        Future<?> save = saver.submit(() -> {
            try {
                store.save(record);
            } catch (RuntimeException e) {
                log.error("Could not save game {} to the score store", record.id(), e);
                throw e;
            }
        });
        return new Pending(record, save);
    }

    /** Fire-and-forget save, used from the WebSocket thread (lock / end game). */
    public void persistInBackground(Supplier<GameRecord> change) {
        persist(change);
    }

    /** Saves and waits, so the admin sees an error if Firestore is unreachable. */
    public GameRecord persistAndWait(Supplier<GameRecord> change) {
        Pending p = persist(change);
        if (p.save() != null) waitFor(p.save());
        return p.record();
    }

    public GameRecord setLiveRoundScores(int roundNumber, Map<String, Integer> scores) {
        return persistAndWait(() -> session.setRoundScores(roundNumber, scores));
    }

    /** The game held in memory (what the admin page's score table shows), even if it has no rounds yet. */
    public GameRecord liveGame() {
        return session.currentGame();
    }

    // ------------------------------------------------------------ saved games

    public List<GameRecord> listGames() {
        List<GameRecord> games = new ArrayList<>(inQueue(store::list));
        // a game that is still running always shows its newest state from memory; once it has
        // ended, the stored copy is the only one (so deleting it really removes it)
        GameRecord live = session.currentGame();
        if (live.inProgress() && !live.rounds().isEmpty()) {
            games.removeIf(g -> g.id().equals(live.id()));
            games.add(0, live);
        }
        return games;
    }

    public GameRecord getGame(String id) {
        GameRecord live = session.currentGame();
        if (live.id().equals(id) && live.inProgress()) return live;
        return inQueue(() -> store.find(id)).orElseThrow(() -> new GameException(HttpStatus.NOT_FOUND, "Game not found."));
    }

    /**
     * Applies edits from the scores screen: new scores per round, rounds added by hand, rounds removed.
     * Rounds are matched by their original number so who-buzzed information is kept.
     */
    public GameRecord updateGame(String id, GameUpdateRequest request) {
        if (request == null || request.rounds() == null) {
            throw new GameException(HttpStatus.BAD_REQUEST, "Nothing to save.");
        }
        boolean live = session.currentGameId().equals(id) && session.currentGame().inProgress();
        if (live) {
            return persistAndWait(() -> session.replaceRounds(applyEdits(session.currentGame(), request)));
        }
        GameRecord saved = inQueue(() -> store.find(id))
                .orElseThrow(() -> new GameException(HttpStatus.NOT_FOUND, "Game not found."));
        GameRecord updated = saved.withRounds(applyEdits(saved, request));
        return persistAndWait(() -> updated);
    }

    public void deleteGame(String id) {
        if (session.currentGameId().equals(id) && session.currentGame().inProgress()) {
            throw new GameException(HttpStatus.CONFLICT, "This game is still running. End it on the admin page first.");
        }
        boolean stored = inQueue(() -> store.delete(id));
        boolean inMemory = session.discardFinishedGame(id); // also clears the admin page's score table
        if (!stored && !inMemory) {
            throw new GameException(HttpStatus.NOT_FOUND, "Game not found.");
        }
    }

    static List<RoundRecord> applyEdits(GameRecord game, GameUpdateRequest request) {
        Map<Integer, RoundRecord> existing = new HashMap<>();
        for (RoundRecord r : game.rounds()) existing.put(r.number(), r);
        Set<String> players = new HashSet<>();
        game.players().forEach(p -> players.add(p.username()));

        List<RoundRecord> result = new ArrayList<>();
        Set<Integer> used = new HashSet<>();
        for (GameUpdateRequest.RoundEdit edit : request.rounds()) {
            Map<String, Integer> scores = GameSessionService.validateScores(edit.scores(), players);
            RoundRecord base = edit.number() == null ? null : existing.get(edit.number());
            if (base != null && used.add(base.number())) {
                result.add(base.withScores(scores));
            } else {
                // added by hand on the scores screen (e.g. a bonus round): no buzz information
                result.add(new RoundRecord(0, null, null, List.of(), scores));
            }
        }
        List<RoundRecord> renumbered = new ArrayList<>();
        for (RoundRecord r : result) renumbered.add(r.withNumber(renumbered.size() + 1));
        return renumbered;
    }

    /**
     * Runs a store call on the saver thread and waits for it, so it happens after any save
     * that is still pending (e.g. the one queued by "End game" a moment ago).
     */
    private <T> T inQueue(java.util.concurrent.Callable<T> call) {
        return waitFor(saver.submit(call));
    }

    private static <T> T waitFor(Future<T> f) {
        try {
            return f.get(SAVE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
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

    /** A record that was queued for saving, and its pending save. */
    public record Pending(GameRecord record, Future<?> save) {
    }
}
