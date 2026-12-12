package com.buzzer.account;

import com.buzzer.score.FirestoreGameRecordStore;
import com.buzzer.score.GameRecordStore;
import com.buzzer.score.InMemoryGameRecordStore;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.firestore.Firestore;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.cloud.FirestoreClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/**
 * Picks where player accounts and game scores are stored.
 *
 *  ACCOUNT_STORE=firestore  - always Firestore; startup fails without credentials
 *  ACCOUNT_STORE=memory     - in memory (local testing; lost on restart)
 *  ACCOUNT_STORE=auto       - (default) Firestore if credentials are configured, otherwise memory
 *
 * Credentials, first one found wins:
 *  FIREBASE_SERVICE_ACCOUNT        - the service-account JSON itself (raw or base64), handy on Render
 *  GOOGLE_APPLICATION_CREDENTIALS  - path to the service-account JSON file
 */
@Configuration
public class AccountStoreConfig {

    private static final Logger log = LoggerFactory.getLogger(AccountStoreConfig.class);

    /** The Firestore connection, or {@code firestore == null} when running in memory. */
    public record Storage(Firestore firestore) {
        public boolean inMemory() {
            return firestore == null;
        }
    }

    @Bean
    public Storage storage(
            @Value("${accounts.store:auto}") String mode,
            @Value("${firebase.service-account:}") String serviceAccountJson,
            @Value("${firebase.credentials-file:}") String credentialsFile,
            @Value("${firebase.project-id:}") String projectId) throws IOException {

        String m = mode.trim().toLowerCase(Locale.ROOT);
        boolean hasCredentials = !serviceAccountJson.isBlank() || !credentialsFile.isBlank();

        if (m.equals("memory") || (m.equals("auto") && !hasCredentials)) {
            log.warn("Player accounts and game scores are stored IN MEMORY and will be lost on restart. "
                    + "Set FIREBASE_SERVICE_ACCOUNT (or GOOGLE_APPLICATION_CREDENTIALS) to use Firestore.");
            return new Storage(null);
        }
        if (!m.equals("firestore") && !m.equals("auto")) {
            throw new IllegalStateException("ACCOUNT_STORE must be auto, firestore or memory, not '" + mode + "'");
        }
        if (!hasCredentials) {
            throw new IllegalStateException("ACCOUNT_STORE=firestore but neither FIREBASE_SERVICE_ACCOUNT "
                    + "nor GOOGLE_APPLICATION_CREDENTIALS is set.");
        }

        GoogleCredentials credentials;
        try (InputStream in = openCredentials(serviceAccountJson, credentialsFile)) {
            credentials = GoogleCredentials.fromStream(in);
        }
        FirebaseOptions.Builder options = FirebaseOptions.builder().setCredentials(credentials);
        if (!projectId.isBlank()) options.setProjectId(projectId);

        FirebaseApp app = FirebaseApp.getApps().isEmpty()
                ? FirebaseApp.initializeApp(options.build())
                : FirebaseApp.getInstance();
        return new Storage(FirestoreClient.getFirestore(app));
    }

    @Bean
    public PlayerAccountStore playerAccountStore(Storage storage,
            @Value("${firebase.players-collection:players}") String collection) {
        if (storage.inMemory()) return new InMemoryPlayerAccountStore();
        log.info("Player accounts are stored in Firestore collection '{}'.", collection);
        return new FirestorePlayerAccountStore(storage.firestore(), collection);
    }

    @Bean
    public AvatarStore avatarStore(Storage storage,
            @Value("${firebase.avatars-collection:avatars}") String collection) {
        if (storage.inMemory()) return new InMemoryAvatarStore();
        log.info("Profile photos are stored in Firestore collection '{}'.", collection);
        return new FirestoreAvatarStore(storage.firestore(), collection);
    }

    @Bean
    public GameRecordStore gameRecordStore(Storage storage,
            @Value("${firebase.games-collection:games}") String collection) {
        if (storage.inMemory()) return new InMemoryGameRecordStore();
        log.info("Game scores are stored in Firestore collection '{}'.", collection);
        return new FirestoreGameRecordStore(storage.firestore(), collection);
    }

    private static InputStream openCredentials(String json, String file) throws IOException {
        if (!json.isBlank()) {
            String trimmed = json.trim();
            byte[] bytes = trimmed.startsWith("{")
                    ? trimmed.getBytes(StandardCharsets.UTF_8)
                    : Base64.getDecoder().decode(trimmed);
            return new ByteArrayInputStream(bytes);
        }
        return new FileInputStream(file);
    }
}
