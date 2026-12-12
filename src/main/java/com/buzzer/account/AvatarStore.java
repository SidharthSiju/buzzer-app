package com.buzzer.account;

import java.util.Optional;

/** Profile photos (small JPEGs), one per player. Firestore when deployed, memory for local testing. */
public interface AvatarStore {

    void put(String username, byte[] jpeg);

    Optional<byte[]> find(String username);

    void delete(String username);
}
