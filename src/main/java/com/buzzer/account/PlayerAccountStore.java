package com.buzzer.account;

import java.util.List;
import java.util.Optional;

/** Persistence for player accounts. Implemented by Firestore (deployed) and in-memory (local testing). */
public interface PlayerAccountStore {

    /** @param username lower-case username */
    Optional<PlayerAccount> find(String username);

    /** All accounts, sorted by username. */
    List<PlayerAccount> list();

    /** @return false if an account with that username already exists */
    boolean create(PlayerAccount account);

    /** @return false if the account does not exist */
    boolean updatePasswordHash(String username, String passwordHash);

    /** Sets or clears ({@code null}) the profile photo version. @return false if the account does not exist */
    boolean updatePhotoVersion(String username, Long photoVersion);

    /** @return false if the account did not exist */
    boolean delete(String username);
}
