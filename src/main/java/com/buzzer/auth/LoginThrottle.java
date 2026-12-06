package com.buzzer.auth;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Simple brute-force guard: after {@value #MAX_FAILURES} wrong passwords for the same account
 * within the window, further attempts are refused until the window runs out.
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    private static final long WINDOW_MS = Duration.ofMinutes(10).toMillis();

    private record Attempts(int failures, long windowStart) {
    }

    private final Map<String, Attempts> attempts = new ConcurrentHashMap<>();

    /** @return true if this key is currently locked out */
    public boolean isLocked(String key) {
        Attempts a = attempts.get(key);
        if (a == null) return false;
        if (System.currentTimeMillis() - a.windowStart() > WINDOW_MS) {
            attempts.remove(key);
            return false;
        }
        return a.failures() >= MAX_FAILURES;
    }

    public void recordFailure(String key) {
        long now = System.currentTimeMillis();
        attempts.merge(key, new Attempts(1, now), (old, n) ->
                now - old.windowStart() > WINDOW_MS ? n : new Attempts(old.failures() + 1, old.windowStart()));
    }

    public void recordSuccess(String key) {
        attempts.remove(key);
    }
}
