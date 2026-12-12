package com.buzzer.score;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts a {@link GameRecord} to and from the plain maps/lists Firestore stores.
 * Firestore gives numbers back as Long or Double, so every number is read through {@link Number}.
 * Games saved by the earlier version (one score list per round, no questions) are read as
 * rounds with a single question.
 */
public final class GameRecordMapper {

    private GameRecordMapper() {
    }

    public static Map<String, Object> toMap(GameRecord g) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", g.id());
        m.put("startedAt", g.startedAt());
        m.put("endedAt", g.endedAt());
        m.put("status", g.status());
        List<Map<String, Object>> players = new ArrayList<>();
        for (PlayerRef p : g.players()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("username", p.username());
            pm.put("displayName", p.displayName());
            players.add(pm);
        }
        m.put("players", players);
        List<Map<String, Object>> rounds = new ArrayList<>();
        for (RoundRecord r : g.rounds()) {
            Map<String, Object> rm = new LinkedHashMap<>();
            rm.put("number", r.number());
            rm.put("finished", r.finished());
            List<Map<String, Object>> questions = new ArrayList<>();
            for (QuestionRecord q : r.questions()) {
                Map<String, Object> qm = new LinkedHashMap<>();
                qm.put("number", q.number());
                qm.put("scores", new LinkedHashMap<String, Object>(q.scores()));
                questions.add(qm);
            }
            rm.put("questions", questions);
            rm.put("totals", new LinkedHashMap<String, Object>(r.totals()));
            rounds.add(rm);
        }
        m.put("rounds", rounds);
        m.put("totals", new LinkedHashMap<String, Object>(g.totals()));
        m.put("roundCount", g.rounds().size());
        m.put("questionCount", g.questionCount());
        return m;
    }

    @SuppressWarnings("unchecked")
    public static GameRecord fromMap(Map<String, Object> m) {
        List<PlayerRef> players = new ArrayList<>();
        for (Object o : list(m.get("players"))) {
            Map<String, Object> pm = (Map<String, Object>) o;
            players.add(new PlayerRef(str(pm.get("username")), str(pm.get("displayName"))));
        }
        List<RoundRecord> rounds = new ArrayList<>();
        for (Object o : list(m.get("rounds"))) {
            Map<String, Object> rm = (Map<String, Object>) o;
            List<QuestionRecord> questions = new ArrayList<>();
            if (rm.containsKey("questions")) {
                for (Object qo : list(rm.get("questions"))) {
                    Map<String, Object> qm = (Map<String, Object>) qo;
                    questions.add(new QuestionRecord(intVal(qm.get("number")), scores(qm.get("scores"))));
                }
            } else if (rm.get("scores") instanceof Map<?, ?>) {
                questions.add(new QuestionRecord(1, scores(rm.get("scores")))); // earlier format
            }
            boolean finished = !(rm.get("finished") instanceof Boolean b) || b;
            rounds.add(RoundRecord.of(intVal(rm.get("number")), finished, questions));
        }
        Long started = longOrNull(m.get("startedAt"));
        return GameRecord.of(str(m.get("id")), started == null ? 0 : started, longOrNull(m.get("endedAt")),
                m.get("status") == null ? GameRecord.FINISHED : str(m.get("status")), players, rounds);
    }

    private static Map<String, Integer> scores(Object o) {
        Map<String, Integer> scores = new LinkedHashMap<>();
        if (o instanceof Map<?, ?> sm) sm.forEach((k, v) -> scores.put(String.valueOf(k), intVal(v)));
        return scores;
    }

    private static List<?> list(Object o) {
        return o instanceof List<?> l ? l : List.of();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static int intVal(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }

    private static Long longOrNull(Object o) {
        return o instanceof Number n ? n.longValue() : null;
    }
}
