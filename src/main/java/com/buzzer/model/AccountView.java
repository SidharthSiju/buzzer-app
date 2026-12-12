package com.buzzer.model;

/**
 * What the admin pages see for each player account (never the password hash).
 *
 * @param online   logged in to the buzzer right now
 * @param photoUrl the profile photo, or null if the player has none
 */
public record AccountView(String username, String displayName, boolean online, String photoUrl) {
}
