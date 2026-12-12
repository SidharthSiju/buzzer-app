package com.buzzer.account;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Local-testing store. Everything is lost when the app restarts. */
public class InMemoryAvatarStore implements AvatarStore {

    private final Map<String, byte[]> images = new ConcurrentHashMap<>();

    @Override
    public void put(String username, byte[] jpeg) {
        images.put(username, jpeg.clone());
    }

    @Override
    public Optional<byte[]> find(String username) {
        byte[] b = images.get(username);
        return b == null ? Optional.empty() : Optional.of(b.clone());
    }

    @Override
    public void delete(String username) {
        images.remove(username);
    }
}
