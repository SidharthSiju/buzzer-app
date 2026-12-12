package com.buzzer.model;

/** New player account. {@code photo}: optional profile photo as a data URL (JPEG or PNG). */
public record CreateAccountRequest(String username, String displayName, String password, String photo) {
}
