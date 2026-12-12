package com.buzzer.account;

/**
 * A stored player login. {@code username} is always lower-case and is also the Firestore document id.
 * The password is never stored, only its BCrypt hash.
 *
 * @param photoVersion when the profile photo was last set (epoch millis), or null if the player has no photo.
 *                     It goes into the photo's URL, so browsers fetch a changed photo instead of a cached one.
 */
public record PlayerAccount(String username, String displayName, String passwordHash, Long photoVersion) {

    public PlayerAccount(String username, String displayName, String passwordHash) {
        this(username, displayName, passwordHash, null);
    }

    public PlayerAccount withPasswordHash(String hash) {
        return new PlayerAccount(username, displayName, hash, photoVersion);
    }

    public PlayerAccount withPhotoVersion(Long version) {
        return new PlayerAccount(username, displayName, passwordHash, version);
    }

    /** URL of the profile photo (served by AvatarController), or null if there is none. */
    public String photoUrl() {
        return photoVersion == null ? null : "/api/avatars/" + username + "?v=" + photoVersion;
    }
}
