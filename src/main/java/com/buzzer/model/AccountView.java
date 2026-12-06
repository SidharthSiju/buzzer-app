package com.buzzer.model;

/** What the admin page sees for each player account (never the password hash). */
public record AccountView(String username, String displayName, boolean online) {
}
