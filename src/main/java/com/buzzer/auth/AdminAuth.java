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
 * Admin login. The admin's username and password come from the ADMIN_USERNAME / ADMIN_PASSWORD
 * environment variables (never stored in Firestore). A successful login returns a random session
 * token that the admin page sends with every request (X-Admin-Token header / adminToken STOMP header).
 */
@Component
public class AdminAuth {

    private static final Logger log = LoggerFactory.getLogger(AdminAuth.class);
    private static final Duration SESSION_TTL = Duration.ofHours(12);

    private final String username;
    private final String password;
    private final SecureRandom random = new SecureRandom();
    /** token -> expiry (epoch millis) */
    private final Map<String, Long> sessions = new ConcurrentHashMap<>();
    /** Read-only tokens for the big display screen: token -> expiry (epoch millis) */
    private final Map<String, Long> displayTokens = new ConcurrentHashMap<>();

    public AdminAuth(@Value("${admin.username:admin}") String username,
                     @Value("${admin.password:}") String password) {
        this.username = username.trim().toLowerCase(Locale.ROOT);
        if (password.isBlank()) {
            // Never fall back to a guessable default: generate one and print it once.
            password = newToken().substring(0, 16);
            log.warn("ADMIN_PASSWORD is not set. Generated a one-time admin password for this run: {}  "
                    + "(username: {}). Set ADMIN_PASSWORD before deploying!", password, this.username);
        }
        this.password = password;
    }

    /** @return a new session token, or null if the credentials are wrong */
    public String login(String candidateUser, String candidatePassword) {
        if (candidateUser == null || candidatePassword == null) return null;
        boolean userOk = constantTimeEquals(username, candidateUser.trim().toLowerCase(Locale.ROOT));
        boolean passOk = constantTimeEquals(password, candidatePassword);
        if (!(userOk & passOk)) return null;
        purgeExpired();
        String token = newToken();
        sessions.put(token, System.currentTimeMillis() + SESSION_TTL.toMillis());
        return token;
    }

    public boolean isValid(String token) {
        return check(sessions, token);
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
        return check(displayTokens, token);
    }

    private static boolean check(Map<String, Long> tokens, String token) {
        if (token == null) return false;
        Long expiry = tokens.get(token);
        if (expiry == null) return false;
        if (expiry < System.currentTimeMillis()) {
            tokens.remove(token);
            return false;
        }
        return true;
    }

    private void purgeExpired() {
        long now = System.currentTimeMillis();
        sessions.values().removeIf(exp -> exp < now);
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
