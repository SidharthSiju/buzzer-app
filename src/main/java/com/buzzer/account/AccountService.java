package com.buzzer.account;

import com.buzzer.service.GameException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Creating, checking and managing player accounts, including their profile photos. */
@Service
public class AccountService {

    private static final Pattern USERNAME = Pattern.compile("[a-z0-9._-]{3,30}");
    private static final int MAX_DISPLAY_NAME = 20;
    private static final int MIN_PASSWORD = 6;
    private static final int MAX_PASSWORD_BYTES = 72; // BCrypt ignores anything longer

    private final PlayerAccountStore store;
    private final AvatarStore avatars;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    /** Compared against when the username does not exist, so a wrong username takes as long as a wrong password. */
    private final String dummyHash;

    public AccountService(PlayerAccountStore store, AvatarStore avatars) {
        this.store = store;
        this.avatars = avatars;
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
        return create(rawUsername, rawDisplayName, password, null);
    }

    /**
     * @param photoDataUrl optional profile photo as a data URL (JPEG or PNG); it's checked, cropped and
     *                     shrunk to a small JPEG before anything is saved
     */
    public PlayerAccount create(String rawUsername, String rawDisplayName, String password, String photoDataUrl) {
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
        // check the photo before saving anything, so a bad photo doesn't leave a half-made account
        byte[] photo = photoDataUrl == null || photoDataUrl.isBlank() ? null : AvatarImages.fromDataUrl(photoDataUrl);
        if (store.find(username).isPresent()) {
            throw new GameException(HttpStatus.CONFLICT, "Username \"" + username + "\" is already taken.");
        }
        Long photoVersion = null;
        if (photo != null) {
            avatars.put(username, photo);
            photoVersion = System.currentTimeMillis();
        }
        PlayerAccount account = new PlayerAccount(username, displayName, encoder.encode(password), photoVersion);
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
        String username = normalizeUsername(rawUsername);
        if (!store.delete(username)) {
            throw new GameException(HttpStatus.NOT_FOUND, "No such player.");
        }
        avatars.delete(username);
    }

    /** Sets or replaces a player's profile photo. @return the updated account */
    public PlayerAccount setPhoto(String rawUsername, String photoDataUrl) {
        String username = normalizeUsername(rawUsername);
        PlayerAccount account = store.find(username)
                .orElseThrow(() -> new GameException(HttpStatus.NOT_FOUND, "No such player."));
        byte[] photo = AvatarImages.fromDataUrl(photoDataUrl);
        avatars.put(username, photo);
        long version = System.currentTimeMillis();
        store.updatePhotoVersion(username, version);
        return account.withPhotoVersion(version);
    }

    /** Removes a player's profile photo. @return the updated account */
    public PlayerAccount removePhoto(String rawUsername) {
        String username = normalizeUsername(rawUsername);
        PlayerAccount account = store.find(username)
                .orElseThrow(() -> new GameException(HttpStatus.NOT_FOUND, "No such player."));
        store.updatePhotoVersion(username, null);
        avatars.delete(username);
        return account.withPhotoVersion(null);
    }

    /** The stored photo (a small JPEG), if the player has one. */
    public Optional<byte[]> photo(String rawUsername) {
        return avatars.find(normalizeUsername(rawUsername));
    }

    /** username -> photo URL, for players that have a photo. */
    public Map<String, String> photoUrls() {
        Map<String, String> urls = new HashMap<>();
        for (PlayerAccount a : store.list()) if (a.photoUrl() != null) urls.put(a.username(), a.photoUrl());
        return urls;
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
