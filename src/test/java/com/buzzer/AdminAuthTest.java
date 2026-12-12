package com.buzzer;

import com.buzzer.auth.AdminAuth;
import com.buzzer.auth.LoginThrottle;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AdminAuthTest {

    private AdminAuth auth() {
        return new AdminAuth("Admin", "buzz-pass", "scorer", "score-pass");
    }

    @Test
    void eachAdminGetsTheirOwnRole() {
        AdminAuth auth = auth();
        AdminAuth.Login buzzer = auth.login(" ADMIN ", "buzz-pass");
        AdminAuth.Login scorer = auth.login("scorer", "score-pass");
        assertEquals(AdminAuth.Role.BUZZER, buzzer.role());
        assertEquals(AdminAuth.Role.SCORER, scorer.role());
        assertTrue(auth.hasRole(buzzer.token(), AdminAuth.Role.BUZZER));
        assertFalse(auth.hasRole(scorer.token(), AdminAuth.Role.BUZZER), "scorer can't run the buzzers");
        assertTrue(auth.isValid(scorer.token()), "both are admins (accounts, display)");
    }

    @Test
    void wrongCredentials() {
        AdminAuth auth = auth();
        assertNull(auth.login("admin", "score-pass"), "the other admin's password doesn't work");
        assertNull(auth.login("scorer", "buzz-pass"));
        assertNull(auth.login("someone", "buzz-pass"));
        assertNull(auth.login(null, null));
        assertFalse(auth.isValid("made-up"));
    }

    @Test
    void logout() {
        AdminAuth auth = auth();
        String t = auth.login("scorer", "score-pass").token();
        auth.logout(t);
        assertNull(auth.roleOf(t));
    }

    @Test
    void usernamesMustDiffer() {
        assertThrows(IllegalStateException.class, () -> new AdminAuth("same", "a-pass", "SAME", "b-pass"));
    }

    @Test
    void displayTokensAreSeparateFromAdminSessions() {
        AdminAuth auth = auth();
        String admin = auth.login("admin", "buzz-pass").token();
        String display = auth.issueDisplayToken();
        assertTrue(auth.isValidDisplay(display));
        assertFalse(auth.isValid(display), "display token can't act as admin");
        assertFalse(auth.isValidDisplay(admin), "admin token is not a display token");
        auth.logout(admin);
        assertTrue(auth.isValidDisplay(display), "display keeps working after the admin logs out");
    }

    @Test
    void missingPasswordsAreNeverEmptyOrGuessable() {
        AdminAuth auth = new AdminAuth("admin", "", "scorer", "");
        assertNull(auth.login("admin", ""));
        assertNull(auth.login("admin", "admin"));
        assertNull(auth.login("scorer", ""));
        assertNull(auth.login("scorer", "changeme"));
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
