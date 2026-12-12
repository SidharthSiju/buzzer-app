package com.buzzer.controller;

import com.buzzer.account.AccountService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Serves profile photos: GET /api/avatars/{username}?v={photoVersion}.
 *
 * Public (like the player names already shown on the display screen), because an &lt;img&gt; tag can't send
 * a login token. The URL carries the photo's version, so browsers may cache each photo for a year: a
 * changed photo gets a new URL. That way the display screen and phones download each photo only once
 * instead of reading Firestore on every page load.
 */
@RestController
public class AvatarController {

    private static final Pattern USERNAME = Pattern.compile("[a-z0-9._-]{3,30}");

    private final AccountService accounts;

    public AvatarController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/api/avatars/{username}")
    public ResponseEntity<byte[]> avatar(@PathVariable String username) {
        String u = AccountService.normalizeUsername(username);
        if (!USERNAME.matcher(u).matches()) return ResponseEntity.notFound().build();
        return accounts.photo(u)
                .map(bytes -> ResponseEntity.ok()
                        .contentType(MediaType.IMAGE_JPEG)
                        .cacheControl(CacheControl.maxAge(365, TimeUnit.DAYS).cachePublic().immutable())
                        .body(bytes))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
