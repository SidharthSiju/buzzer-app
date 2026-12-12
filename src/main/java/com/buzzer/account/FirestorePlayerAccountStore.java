package com.buzzer.account;

import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.QueryDocumentSnapshot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Player accounts in Firestore.
 *
 * Collection {@code players} (configurable), one document per account, document id = lower-case username:
 * <pre>
 *   username:     "sara"
 *   displayName:  "Sara"
 *   passwordHash: "$2a$10$..."   (BCrypt)
 *   photoVersion: 1765540000000  (when the profile photo was set; missing/null = no photo,
 *                                 the photo itself is in the "avatars" collection)
 *   createdAt:    server timestamp
 * </pre>
 * The server talks to Firestore with the Admin SDK, which bypasses security rules,
 * so the rules can (and should) deny all direct client access.
 */
public class FirestorePlayerAccountStore implements PlayerAccountStore {

    private static final long TIMEOUT_SECONDS = 10;

    private final CollectionReference players;

    public FirestorePlayerAccountStore(Firestore firestore, String collection) {
        this.players = firestore.collection(collection);
    }

    @Override
    public Optional<PlayerAccount> find(String username) {
        DocumentSnapshot doc = await(players.document(username).get());
        return doc.exists() ? Optional.of(toAccount(doc)) : Optional.empty();
    }

    @Override
    public List<PlayerAccount> list() {
        List<PlayerAccount> result = new ArrayList<>();
        for (QueryDocumentSnapshot doc : await(players.orderBy("username").get()).getDocuments()) {
            result.add(toAccount(doc));
        }
        return result;
    }

    @Override
    public boolean create(PlayerAccount account) {
        Map<String, Object> data = new HashMap<>();
        data.put("username", account.username());
        data.put("displayName", account.displayName());
        data.put("passwordHash", account.passwordHash());
        data.put("createdAt", FieldValue.serverTimestamp());
        if (account.photoVersion() != null) data.put("photoVersion", account.photoVersion());
        if (find(account.username()).isPresent()) return false;
        try {
            await(players.document(account.username()).create(data)); // create() never overwrites
            return true;
        } catch (FirestoreAccessException e) {
            if (find(account.username()).isPresent()) return false; // created concurrently
            throw e;
        }
    }

    @Override
    public boolean updatePasswordHash(String username, String passwordHash) {
        if (find(username).isEmpty()) return false;
        await(players.document(username).update("passwordHash", passwordHash));
        return true;
    }

    @Override
    public boolean updatePhotoVersion(String username, Long photoVersion) {
        if (find(username).isEmpty()) return false;
        await(players.document(username).update("photoVersion", photoVersion));
        return true;
    }

    @Override
    public boolean delete(String username) {
        if (find(username).isEmpty()) return false;
        await(players.document(username).delete());
        return true;
    }

    private static PlayerAccount toAccount(DocumentSnapshot doc) {
        String username = doc.getString("username");
        return new PlayerAccount(
                username != null ? username : doc.getId(),
                doc.getString("displayName"),
                doc.getString("passwordHash"),
                doc.getLong("photoVersion"));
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

    /** Wraps any Firestore failure; the cause is the original exception. */
    public static class FirestoreAccessException extends RuntimeException {
        public FirestoreAccessException(Throwable cause) {
            super("Firestore request failed: " + cause.getMessage(), cause);
        }
    }
}
