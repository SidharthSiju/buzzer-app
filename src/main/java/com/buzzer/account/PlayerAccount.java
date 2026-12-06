package com.buzzer.account;

/**
 * A stored player login. {@code username} is always lower-case and is also the Firestore document id.
 * The password is never stored, only its BCrypt hash.
 */
public record PlayerAccount(String username, String displayName, String passwordHash) {
}
