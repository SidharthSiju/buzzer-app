package com.buzzer.controller;

import com.buzzer.account.AccountService;
import com.buzzer.account.PlayerAccount;
import com.buzzer.auth.AdminAuth;
import com.buzzer.auth.LoginThrottle;
import com.buzzer.model.LoginRequest;
import com.buzzer.model.PlayerInfo;
import com.buzzer.service.GameException;
import com.buzzer.service.GameSessionService;
import com.buzzer.service.StatePublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Player and admin login / logout. */
@RestController
@RequestMapping("/api")
public class AuthController {

    private static final String WRONG_CREDENTIALS = "Wrong username or password.";
    private static final String LOCKED = "Too many wrong attempts. Try again in a few minutes.";

    private final AccountService accounts;
    private final AdminAuth adminAuth;
    private final LoginThrottle throttle;
    private final GameSessionService sessionService;
    private final StatePublisher publisher;

    public AuthController(AccountService accounts, AdminAuth adminAuth, LoginThrottle throttle,
                          GameSessionService sessionService, StatePublisher publisher) {
        this.accounts = accounts;
        this.adminAuth = adminAuth;
        this.throttle = throttle;
        this.sessionService = sessionService;
        this.publisher = publisher;
    }

    // ------------------------------------------------------------------ players

    @PostMapping("/auth/login")
    public PlayerInfo playerLogin(@RequestBody LoginRequest request) {
        String key = "player:" + AccountService.normalizeUsername(request.username());
        if (throttle.isLocked(key)) throw new GameException(HttpStatus.TOO_MANY_REQUESTS, LOCKED);

        PlayerAccount account = accounts.authenticate(request.username(), request.password()).orElse(null);
        if (account == null) {
            throttle.recordFailure(key);
            throw new GameException(HttpStatus.UNAUTHORIZED, WRONG_CREDENTIALS);
        }
        throttle.recordSuccess(key);
        PlayerInfo player = sessionService.loginPlayer(account.username(), account.displayName(), account.photoUrl());
        publisher.publish(); // everyone sees the new player
        return player;
    }

    @PostMapping("/auth/logout")
    public Map<String, String> playerLogout(@RequestHeader(value = "X-Player-Token", required = false) String token) {
        if (sessionService.logoutToken(token)) publisher.publish();
        return Map.of("status", "ok");
    }

    // -------------------------------------------------------------------- admin

    @PostMapping("/auth/admin/login")
    public Map<String, String> adminLogin(@RequestBody LoginRequest request) {
        String key = "admin";
        if (throttle.isLocked(key)) throw new GameException(HttpStatus.TOO_MANY_REQUESTS, LOCKED);

        AdminAuth.Login login = adminAuth.login(request.username(), request.password());
        if (login == null) {
            throttle.recordFailure(key);
            throw new GameException(HttpStatus.UNAUTHORIZED, "Wrong admin username or password.");
        }
        throttle.recordSuccess(key);
        // the page uses the role to open the buzzer admin page or the scorer page
        return Map.of("adminToken", login.token(), "role", login.role().name().toLowerCase(java.util.Locale.ROOT));
    }

    @PostMapping("/auth/admin/logout")
    public Map<String, String> adminLogout(@RequestHeader(value = "X-Admin-Token", required = false) String token) {
        adminAuth.logout(token);
        return Map.of("status", "ok");
    }

    // --------------------------------------------------------------------- misc

    /**
     * Keep-alive: the admin page and the display screen POST here every 10 minutes so a free
     * Render instance (which sleeps after 15 idle minutes) stays awake during the competition.
     */
    @RequestMapping(value = "/ping", method = {RequestMethod.GET, RequestMethod.POST})
    public Map<String, String> ping() {
        return Map.of("status", "ok");
    }
}
