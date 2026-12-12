package com.buzzer.score;

import com.buzzer.account.FirestorePlayerAccountStore.FirestoreAccessException;
import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.QueryDocumentSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Games in Firestore: collection {@code games} (configurable), one document per game,
 * document id = game id. See {@link GameRecordMapper} for the fields.
 */
public class FirestoreGameRecordStore implements GameRecordStore {

    private static final long TIMEOUT_SECONDS = 15;
    private static final int LIST_LIMIT = 200;

    private final CollectionReference games;

    public FirestoreGameRecordStore(Firestore firestore, String collection) {
        this.games = firestore.collection(collection);
    }

    @Override
    public void save(GameRecord game) {
        await(games.document(game.id()).set(GameRecordMapper.toMap(game)));
    }

    @Override
    public Optional<GameRecord> find(String id) {
        DocumentSnapshot doc = await(games.document(id).get());
        Map<String, Object> data = doc.exists() ? doc.getData() : null;
        return data == null ? Optional.empty() : Optional.of(GameRecordMapper.fromMap(data));
    }

    @Override
    public List<GameRecord> list() {
        List<GameRecord> result = new ArrayList<>();
        Query q = games.orderBy("startedAt", Query.Direction.DESCENDING).limit(LIST_LIMIT);
        for (QueryDocumentSnapshot doc : await(q.get()).getDocuments()) {
            result.add(GameRecordMapper.fromMap(doc.getData()));
        }
        return result;
    }

    @Override
    public boolean delete(String id) {
        if (!await(games.document(id).get()).exists()) return false;
        await(games.document(id).delete());
        return true;
    }

    private static <T> T await(ApiFuture<T> future) {
        try {
            return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new FirestoreAccessException(e);
        } catch (ExecutionException e) {
            throw new FirestoreAccessException(e.getCause() != null ? e.getCause() : e);
        } catch (TimeoutException e) {
            throw new FirestoreAccessException(e);
        }
    }
}
