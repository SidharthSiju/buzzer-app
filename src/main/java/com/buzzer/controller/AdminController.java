package com.buzzer.controller;

import com.buzzer.account.AccountService;
import com.buzzer.account.PlayerAccount;
import com.buzzer.auth.AdminAuth;
import com.buzzer.model.AccountView;
import com.buzzer.model.CreateAccountRequest;
import com.buzzer.model.PasswordRequest;
import com.buzzer.service.GameException;
import com.buzzer.service.GameSessionService;
import com.buzzer.service.StatePublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Admin-only REST endpoints. Every call needs a valid X-Admin-Token header (from /api/auth/admin/login). */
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

    /** Lets the admin page check that its stored token is still valid. */
    @GetMapping("/session")
    public Map<String, String> session(@RequestHeader(value = HEADER, required = false) String token) {
        requireAdmin(token);
        return Map.of("status", "ok");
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
        requireAdmin(token);
        sessionService.newGame();
        publisher.publish();
        return Map.of("status", "ok");
    }

    // ---------------------------------------------------------- player accounts

    @GetMapping("/accounts")
    public List<AccountView> listAccounts(@RequestHeader(value = HEADER, required = false) String token) {
        requireAdmin(token);
        Set<String> online = sessionService.onlineUsernames();
        return accounts.list().stream()
                .map(a -> new AccountView(a.username(), a.displayName(), online.contains(a.username())))
                .toList();
    }

    @PostMapping("/accounts")
    public AccountView createAccount(@RequestHeader(value = HEADER, required = false) String token,
                                     @RequestBody CreateAccountRequest request) {
        requireAdmin(token);
        PlayerAccount a = accounts.create(request.username(), request.displayName(), request.password());
        return new AccountView(a.username(), a.displayName(), false);
    }

    @PostMapping("/accounts/{username}/password")
    public Map<String, String> resetPassword(@RequestHeader(value = HEADER, required = false) String token,
                                             @PathVariable String username,
                                             @RequestBody PasswordRequest request) {
        requireAdmin(token);
        accounts.resetPassword(username, request.password());
        return Map.of("status", "ok");
    }

    @DeleteMapping("/accounts/{username}")
    public Map<String, String> deleteAccount(@RequestHeader(value = HEADER, required = false) String token,
                                             @PathVariable String username) {
        requireAdmin(token);
        accounts.delete(username);
        sessionService.removeUsername(AccountService.normalizeUsername(username));
        publisher.publish();
        return Map.of("status", "ok");
    }

    private void requireAdmin(String token) {
        if (!adminAuth.isValid(token)) {
            throw new GameException(HttpStatus.UNAUTHORIZED, "Admin login required.");
        }
    }
}
