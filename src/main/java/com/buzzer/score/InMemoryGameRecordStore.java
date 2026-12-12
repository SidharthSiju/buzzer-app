package com.buzzer.score;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Local-testing store. Everything is lost when the app restarts. */
public class InMemoryGameRecordStore implements GameRecordStore {

    private final Map<String, GameRecord> games = new ConcurrentHashMap<>();

    @Override
    public void save(GameRecord game) {
        games.put(game.id(), game);
    }

    @Override
    public Optional<GameRecord> find(String id) {
        return Optional.ofNullable(games.get(id));
    }

    @Override
    public List<GameRecord> list() {
        List<GameRecord> all = new ArrayList<>(games.values());
        all.sort(Comparator.comparingLong(GameRecord::startedAt).reversed());
        return all;
    }

    @Override
    public boolean delete(String id) {
        return games.remove(id) != null;
    }
}
