package com.buzzer.account;

import com.buzzer.account.FirestorePlayerAccountStore.FirestoreAccessException;
import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.Blob;
import com.google.cloud.firestore.CollectionReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Profile photos in Firestore: collection {@code avatars} (configurable), document id = username:
 * <pre>
 *   image:       bytes   (256 x 256 JPEG, typically 15-30 KB; Firestore's limit is 1 MiB per document)
 *   contentType: "image/jpeg"
 *   updatedAt:   server timestamp
 * </pre>
 * Kept apart from the "players" documents so listing accounts doesn't download every photo.
 * Firestore is used rather than Cloud Storage because Cloud Storage for Firebase needs the paid
 * Blaze plan, and Render's own disk is wiped on every deploy.
 */
public class FirestoreAvatarStore implements AvatarStore {

    private static final long TIMEOUT_SECONDS = 10;

    private final CollectionReference avatars;

    public FirestoreAvatarStore(Firestore firestore, String collection) {
        this.avatars = firestore.collection(collection);
    }

    @Override
    public void put(String username, byte[] jpeg) {
        Map<String, Object> data = new HashMap<>();
        data.put("image", Blob.fromBytes(jpeg));
        data.put("contentType", "image/jpeg");
        data.put("updatedAt", FieldValue.serverTimestamp());
        await(avatars.document(username).set(data));
    }

    @Override
    public Optional<byte[]> find(String username) {
        DocumentSnapshot doc = await(avatars.document(username).get());
        Blob blob = doc.exists() ? doc.getBlob("image") : null;
        return blob == null ? Optional.empty() : Optional.of(blob.toBytes());
    }

    @Override
    public void delete(String username) {
        await(avatars.document(username).delete());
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
