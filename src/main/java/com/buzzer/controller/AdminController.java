package com.buzzer.controller;

import com.buzzer.account.AccountService;
import com.buzzer.account.PlayerAccount;
import com.buzzer.auth.AdminAuth;
import com.buzzer.model.AccountView;
import com.buzzer.model.CreateAccountRequest;
import com.buzzer.model.PasswordRequest;
import com.buzzer.model.PhotoRequest;
import com.buzzer.service.GameException;
import com.buzzer.service.GameSessionService;
import com.buzzer.service.StatePublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Admin REST endpoints. Every call needs a valid X-Admin-Token header (from /api/auth/admin/login).
 * The display screen link is open to both admins; managing player accounts (and their photos) and
 * starting a new buzzer game are for the buzzer admin only.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private static final String HEADER = "X-Admin-Token";

    private final AdminAuth adminAuth;
    private final AccountService accounts;
    private final GameSessionService sessionService;
    private final StatePublisher publisher;

    public AdminController(AdminAuth adminAuth, AccountService accounts,
                           GameSessionService sessionService, StatePublisher publisher) {
        this.adminAuth = adminAuth;
        this.accounts = accounts;
        this.sessionService = sessionService;
        this.publisher = publisher;
    }

    /** Lets an admin page check that its stored token is still valid, and which kind of admin it is. */
    @GetMapping("/session")
    public Map<String, String> session(@RequestHeader(value = HEADER, required = false) String token) {
        requireAdmin(token);
        return Map.of("status", "ok", "role", adminAuth.roleOf(token).name().toLowerCase(java.util.Locale.ROOT));
    }

    /** Read-only access for the big display screen (opened from the admin page). */
    @PostMapping("/display-token")
    public Map<String, String> displayToken(@RequestHeader(value = HEADER, required = false) String token) {
        requireAdmin(token);
        return Map.of("displayToken", adminAuth.issueDisplayToken());
    }

    /** Starts over after "End game": empty lobby, logins open again. */
    @PostMapping("/new-game")
    public Map<String, String> newGame(@RequestHeader(value = HEADER, required = false) String token) {
        requireBuzzerAdmin(token);
        sessionService.newGame();
        publisher.publish();
        return Map.of("status", "ok");
    }

    // ---------------------------------------------------------- player accounts

    @GetMapping("/accounts")
    public List<AccountView> listAccounts(@RequestHeader(value = HEADER, required = false) String token) {
        requireBuzzerAdmin(token);
        Set<String> online = sessionService.onlineUsernames();
        return accounts.list().stream()
                .map(a -> new AccountView(a.username(), a.displayName(), online.contains(a.username()), a.photoUrl()))
                .toList();
    }

    @PostMapping("/accounts")
    public AccountView createAccount(@RequestHeader(value = HEADER, required = false) String token,
                                     @RequestBody CreateAccountRequest request) {
        requireBuzzerAdmin(token);
        PlayerAccount a = accounts.create(request.username(), request.displayName(), request.password(), request.photo());
        return new AccountView(a.username(), a.displayName(), false, a.photoUrl());
    }

    @PostMapping("/accounts/{username}/password")
    public Map<String, String> resetPassword(@RequestHeader(value = HEADER, required = false) String token,
                                             @PathVariable String username,
                                             @RequestBody PasswordRequest request) {
        requireBuzzerAdmin(token);
        accounts.resetPassword(username, request.password());
        return Map.of("status", "ok");
    }

    /** Sets or replaces the player's profile photo (shown from their next login). */
    @PutMapping("/accounts/{username}/photo")
    public AccountView setPhoto(@RequestHeader(value = HEADER, required = false) String token,
                                @PathVariable String username,
                                @RequestBody PhotoRequest request) {
        requireBuzzerAdmin(token);
        PlayerAccount a = accounts.setPhoto(username, request == null ? null : request.photo());
        return new AccountView(a.username(), a.displayName(), sessionService.onlineUsernames().contains(a.username()), a.photoUrl());
    }

    @DeleteMapping("/accounts/{username}/photo")
    public AccountView removePhoto(@RequestHeader(value = HEADER, required = false) String token,
                                   @PathVariable String username) {
        requireBuzzerAdmin(token);
        PlayerAccount a = accounts.removePhoto(username);
        return new AccountView(a.username(), a.displayName(), sessionService.onlineUsernames().contains(a.username()), null);
    }

    @DeleteMapping("/accounts/{username}")
    public Map<String, String> deleteAccount(@RequestHeader(value = HEADER, required = false) String token,
                                             @PathVariable String username) {
        requireBuzzerAdmin(token);
        accounts.delete(username);
        sessionService.removeUsername(AccountService.normalizeUsername(username));
        publisher.publish();
        return Map.of("status", "ok");
    }

    private void requireBuzzerAdmin(String token) {
        requireAdmin(token);
        if (!adminAuth.hasRole(token, AdminAuth.Role.BUZZER)) {
            throw new GameException(HttpStatus.FORBIDDEN, "Only the buzzer admin can do this.");
        }
    }

    private void requireAdmin(String token) {
        if (!adminAuth.isValid(token)) {
            throw new GameException(HttpStatus.UNAUTHORIZED, "Admin login required.");
        }
    }
}
