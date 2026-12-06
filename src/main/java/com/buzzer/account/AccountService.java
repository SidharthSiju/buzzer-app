package com.buzzer.account;

import com.buzzer.service.GameException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Creating, checking and managing player accounts. */
@Service
public class AccountService {

    private static final Pattern USERNAME = Pattern.compile("[a-z0-9._-]{3,30}");
    private static final int MAX_DISPLAY_NAME = 20;
    private static final int MIN_PASSWORD = 6;
    private static final int MAX_PASSWORD_BYTES = 72; // BCrypt ignores anything longer

    private final PlayerAccountStore store;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    /** Compared against when the username does not exist, so a wrong username takes as long as a wrong password. */
    private final String dummyHash;

    public AccountService(PlayerAccountStore store) {
        this.store = store;
        this.dummyHash = encoder.encode("not-a-real-password");
    }

    /** @return the account if username and password match, otherwise empty */
    public Optional<PlayerAccount> authenticate(String rawUsername, String password) {
        String username = normalizeUsername(rawUsername);
        if (username.isEmpty() || password == null || password.isEmpty()) return Optional.empty();
        Optional<PlayerAccount> account = store.find(username);
        String hash = account.map(PlayerAccount::passwordHash).orElse(dummyHash);
        boolean ok = encoder.matches(password, hash);
        return ok ? account : Optional.empty();
    }

    public List<PlayerAccount> list() {
        return store.list();
    }

    public PlayerAccount create(String rawUsername, String rawDisplayName, String password) {
        String username = normalizeUsername(rawUsername);
        if (!USERNAME.matcher(username).matches()) {
            throw new GameException(HttpStatus.BAD_REQUEST,
                    "Username must be 3-30 characters: letters, digits, dot, dash or underscore.");
        }
        String displayName = cleanDisplayName(rawDisplayName == null || rawDisplayName.isBlank() ? rawUsername : rawDisplayName);
        checkPassword(password);
        for (PlayerAccount existing : store.list()) {
            if (existing.displayName() != null && existing.displayName().equalsIgnoreCase(displayName)) {
                throw new GameException(HttpStatus.CONFLICT, "Another player already uses the name \"" + displayName + "\".");
            }
        }
        PlayerAccount account = new PlayerAccount(username, displayName, encoder.encode(password));
        if (!store.create(account)) {
            throw new GameException(HttpStatus.CONFLICT, "Username \"" + username + "\" is already taken.");
        }
        return account;
    }

    public void resetPassword(String rawUsername, String password) {
        checkPassword(password);
        if (!store.updatePasswordHash(normalizeUsername(rawUsername), encoder.encode(password))) {
            throw new GameException(HttpStatus.NOT_FOUND, "No such player.");
        }
    }

    public void delete(String rawUsername) {
        if (!store.delete(normalizeUsername(rawUsername))) {
            throw new GameException(HttpStatus.NOT_FOUND, "No such player.");
        }
    }

    public static String normalizeUsername(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    private static void checkPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD) {
            throw new GameException(HttpStatus.BAD_REQUEST, "Password must be at least " + MIN_PASSWORD + " characters.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
            throw new GameException(HttpStatus.BAD_REQUEST, "Password is too long.");
        }
    }

    static String cleanDisplayName(String raw) {
        String name = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) {
            throw new GameException(HttpStatus.BAD_REQUEST, "Please enter a display name.");
        }
        if (name.codePointCount(0, name.length()) > MAX_DISPLAY_NAME) {
            throw new GameException(HttpStatus.BAD_REQUEST, "Display name is too long (max " + MAX_DISPLAY_NAME + " characters).");
        }
        if (name.codePoints().anyMatch(Character::isISOControl)) {
            throw new GameException(HttpStatus.BAD_REQUEST, "Display name contains invalid characters.");
        }
        return name;
    }
}
