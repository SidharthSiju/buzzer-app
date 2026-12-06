package com.buzzer;

import com.buzzer.auth.AdminAuth;
import com.buzzer.auth.LoginThrottle;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AdminAuthTest {

    @Test
    void loginLogout() {
        AdminAuth auth = new AdminAuth("Admin", "s3cret-pass");
        assertNull(auth.login("admin", "wrong"));
        assertNull(auth.login("someone", "s3cret-pass"));
        String token = auth.login(" ADMIN ", "s3cret-pass");
        assertNotNull(token);
        assertTrue(auth.isValid(token));
        assertFalse(auth.isValid("made-up"));
        assertFalse(auth.isValid(null));
        auth.logout(token);
        assertFalse(auth.isValid(token));
    }

    @Test
    void displayTokensAreSeparateFromAdminSessions() {
        AdminAuth auth = new AdminAuth("admin", "s3cret-pass");
        String admin = auth.login("admin", "s3cret-pass");
        String display = auth.issueDisplayToken();
        assertTrue(auth.isValidDisplay(display));
        assertFalse(auth.isValid(display), "display token can't act as admin");
        assertFalse(auth.isValidDisplay(admin), "admin token is not a display token");
        auth.logout(admin);
        assertTrue(auth.isValidDisplay(display), "display keeps working after the admin logs out");
    }

    @Test
    void missingPasswordIsNeverEmptyOrGuessable() {
        AdminAuth auth = new AdminAuth("admin", "");
        assertNull(auth.login("admin", ""));
        assertNull(auth.login("admin", "admin"));
        assertNull(auth.login("admin", "changeme"));
    }

    @Test
    void throttleLocksAfterRepeatedFailures() {
        LoginThrottle t = new LoginThrottle();
        for (int i = 0; i < 4; i++) t.recordFailure("player:sara");
        assertFalse(t.isLocked("player:sara"));
        t.recordFailure("player:sara");
        assertTrue(t.isLocked("player:sara"));
        assertFalse(t.isLocked("player:omar"), "other accounts unaffected");
        t.recordSuccess("player:sara");
        assertFalse(t.isLocked("player:sara"));
    }
}
