package com.buzzer.score;

import java.util.List;
import java.util.Optional;

/** Persistence for finished and in-progress games. Firestore when deployed, memory for local testing. */
public interface GameRecordStore {

    /** Creates or replaces the game with this id. */
    void save(GameRecord game);

    Optional<GameRecord> find(String id);

    /** Most recent first. */
    List<GameRecord> list();

    /** @return false if it did not exist */
    boolean delete(String id);
}
