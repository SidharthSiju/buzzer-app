package com.buzzer.account;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListMap;

/** Local-testing store. Everything is lost when the app restarts. */
public class InMemoryPlayerAccountStore implements PlayerAccountStore {

    private final Map<String, PlayerAccount> accounts = new ConcurrentSkipListMap<>();

    @Override
    public Optional<PlayerAccount> find(String username) {
        return Optional.ofNullable(accounts.get(username));
    }

    @Override
    public List<PlayerAccount> list() {
        return new ArrayList<>(accounts.values());
    }

    @Override
    public boolean create(PlayerAccount account) {
        return accounts.putIfAbsent(account.username(), account) == null;
    }

    @Override
    public boolean updatePasswordHash(String username, String passwordHash) {
        return accounts.computeIfPresent(username, (k, a) -> a.withPasswordHash(passwordHash)) != null;
    }

    @Override
    public boolean updatePhotoVersion(String username, Long photoVersion) {
        return accounts.computeIfPresent(username, (k, a) -> a.withPhotoVersion(photoVersion)) != null;
    }

    @Override
    public boolean delete(String username) {
        return accounts.remove(username) != null;
    }
}
