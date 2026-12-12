package com.buzzer;

import com.buzzer.account.AccountService;
import com.buzzer.account.InMemoryAvatarStore;
import com.buzzer.account.InMemoryPlayerAccountStore;
import com.buzzer.account.PlayerAccount;
import com.buzzer.service.GameException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AccountServiceTest {

    private AccountService svc;

    @BeforeEach
    void setUp() {
        svc = new AccountService(new InMemoryPlayerAccountStore(), new InMemoryAvatarStore());
    }

    @Test
    void createAndAuthenticate() {
        PlayerAccount a = svc.create("  Sara ", "Sara K", "secret1");
        assertEquals("sara", a.username());
        assertEquals("Sara K", a.displayName());
        assertNotEquals("secret1", a.passwordHash(), "password is hashed");

        assertTrue(svc.authenticate("SARA", "secret1").isPresent(), "username is case-insensitive");
        assertTrue(svc.authenticate("sara", "wrong").isEmpty());
        assertTrue(svc.authenticate("nobody", "secret1").isEmpty());
        assertTrue(svc.authenticate("sara", "").isEmpty());
    }

    @Test
    void displayNameDefaultsToUsername() {
        assertEquals("omar", svc.create("omar", "", "secret1").displayName());
    }

    @Test
    void validation() {
        assertThrows(GameException.class, () -> svc.create("ab", "X", "secret1"), "username too short");
        assertThrows(GameException.class, () -> svc.create("bad name", "X", "secret1"), "space in username");
        assertThrows(GameException.class, () -> svc.create("valid", "X", "123"), "password too short");
        assertThrows(GameException.class, () -> svc.create("valid", "x".repeat(21), "secret1"), "name too long");
    }

    @Test
    void duplicates() {
        svc.create("sara", "Sara", "secret1");
        assertThrows(GameException.class, () -> svc.create("SARA", "Other", "secret1"), "same username");
        assertThrows(GameException.class, () -> svc.create("sara2", "sara", "secret1"), "same display name");
    }

    @Test
    void resetPasswordAndDelete() {
        svc.create("sara", "Sara", "secret1");
        svc.resetPassword("sara", "newpass1");
        assertTrue(svc.authenticate("sara", "secret1").isEmpty());
        assertTrue(svc.authenticate("sara", "newpass1").isPresent());

        svc.delete("sara");
        assertTrue(svc.authenticate("sara", "newpass1").isEmpty());
        assertThrows(GameException.class, () -> svc.delete("sara"));
        assertThrows(GameException.class, () -> svc.resetPassword("sara", "whatever1"));
    }
}
