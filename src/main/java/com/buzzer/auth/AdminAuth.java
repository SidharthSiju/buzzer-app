package com.buzzer.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Admin logins. There are two kinds of admin, each with its own username and password
 * (environment variables, never stored in Firestore):
 *
 *  BUZZER - runs the buzzers (open / lock questions, kick players, end the buzzer game).
 *           BUZZER_ADMIN_USERNAME / BUZZER_ADMIN_PASSWORD (falls back to ADMIN_USERNAME / ADMIN_PASSWORD)
 *  SCORER - runs the scoring (rounds, questions, points, final totals) and the score history.
 *           SCORER_ADMIN_USERNAME / SCORER_ADMIN_PASSWORD
 *
 * Both can manage player accounts and open the display screen. A successful login returns a random
 * session token that the page sends with every request (X-Admin-Token header / adminToken STOMP header).
 */
@Component
public class AdminAuth {

    public enum Role { BUZZER, SCORER }

    /** A logged-in admin. */
    public record Session(Role role, long expiresAt) {
    }

    /** Result of a successful login. */
    public record Login(String token, Role role) {
    }

    private static final Logger log = LoggerFactory.getLogger(AdminAuth.class);
    private static final Duration SESSION_TTL = Duration.ofHours(12);

    private record Credentials(String username, String password) {
    }

    private final Map<Role, Credentials> credentials = new java.util.EnumMap<>(Role.class);
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    /** Read-only tokens for the big display screen: token -> expiry (epoch millis) */
    private final Map<String, Long> displayTokens = new ConcurrentHashMap<>();

    public AdminAuth(@Value("${admin.buzzer.username:admin}") String buzzerUser,
                     @Value("${admin.buzzer.password:}") String buzzerPassword,
                     @Value("${admin.scorer.username:scorer}") String scorerUser,
                     @Value("${admin.scorer.password:}") String scorerPassword) {
        credentials.put(Role.BUZZER, credentials(Role.BUZZER, buzzerUser, buzzerPassword, "BUZZER_ADMIN_PASSWORD"));
        credentials.put(Role.SCORER, credentials(Role.SCORER, scorerUser, scorerPassword, "SCORER_ADMIN_PASSWORD"));
        if (credentials.get(Role.BUZZER).username().equals(credentials.get(Role.SCORER).username())) {
            throw new IllegalStateException("The buzzer admin and the scorer admin need different usernames "
                    + "(BUZZER_ADMIN_USERNAME / SCORER_ADMIN_USERNAME).");
        }
    }

    private Credentials credentials(Role role, String user, String password, String envName) {
        String u = user.trim().toLowerCase(Locale.ROOT);
        if (password.isBlank()) {
            // Never fall back to a guessable default: generate one and print it once.
            password = newToken().substring(0, 16);
            log.warn("{} is not set. Generated a one-time {} admin password for this run: {}  (username: {}). "
                    + "Set {} before deploying!", envName, role.name().toLowerCase(Locale.ROOT), password, u, envName);
        }
        return new Credentials(u, password);
    }

    /** @return the new session, or null if the credentials match neither admin */
    public Login login(String candidateUser, String candidatePassword) {
        if (candidateUser == null || candidatePassword == null) return null;
        String user = candidateUser.trim().toLowerCase(Locale.ROOT);
        Role matched = null;
        for (Map.Entry<Role, Credentials> e : credentials.entrySet()) {
            // check every admin (no early exit) so the timing doesn't reveal which username exists
            boolean userOk = constantTimeEquals(e.getValue().username(), user);
            boolean passOk = constantTimeEquals(e.getValue().password(), candidatePassword);
            if (userOk & passOk) matched = e.getKey();
        }
        if (matched == null) return null;
        purgeExpired();
        String token = newToken();
        sessions.put(token, new Session(matched, System.currentTimeMillis() + SESSION_TTL.toMillis()));
        return new Login(token, matched);
    }

    /** @return the role of this admin token, or null if it isn't a valid admin session */
    public Role roleOf(String token) {
        if (token == null) return null;
        Session s = sessions.get(token);
        if (s == null) return null;
        if (s.expiresAt() < System.currentTimeMillis()) {
            sessions.remove(token);
            return null;
        }
        return s.role();
    }

    /** Any admin (buzzer or scorer). */
    public boolean isValid(String token) {
        return roleOf(token) != null;
    }

    public boolean hasRole(String token, Role role) {
        return roleOf(token) == role;
    }

    public void logout(String token) {
        if (token != null) sessions.remove(token);
    }

    /**
     * A read-only token for the big display screen. It only lets the screen watch the game,
     * and it keeps working after the admin logs out (so the projector doesn't go blank).
     */
    public String issueDisplayToken() {
        purgeExpired();
        String token = newToken();
        displayTokens.put(token, System.currentTimeMillis() + SESSION_TTL.toMillis());
        return token;
    }

    public boolean isValidDisplay(String token) {
        if (token == null) return false;
        Long expiry = displayTokens.get(token);
        if (expiry == null) return false;
        if (expiry < System.currentTimeMillis()) {
            displayTokens.remove(token);
            return false;
        }
        return true;
    }

    private void purgeExpired() {
        long now = System.currentTimeMillis();
        sessions.values().removeIf(s -> s.expiresAt() < now);
        displayTokens.values().removeIf(exp -> exp < now);
    }

    private String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
