package com.buzzer.score;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts a {@link GameRecord} to and from the plain maps/lists Firestore stores.
 * Firestore gives numbers back as Long or Double, so every number is read through {@link Number}.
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
            rm.put("startedAt", r.startedAt());
            rm.put("endedAt", r.endedAt());
            List<Map<String, Object>> buzzes = new ArrayList<>();
            for (BuzzRef b : r.buzzes()) {
                Map<String, Object> bm = new LinkedHashMap<>();
                bm.put("username", b.username());
                bm.put("displayName", b.displayName());
                bm.put("rank", b.rank());
                bm.put("reactionMs", b.reactionMs());
                buzzes.add(bm);
            }
            rm.put("buzzes", buzzes);
            rm.put("scores", new LinkedHashMap<String, Object>(r.scores()));
            rounds.add(rm);
        }
        m.put("rounds", rounds);
        m.put("totals", new LinkedHashMap<String, Object>(g.totals()));
        m.put("playerCount", g.players().size());
        m.put("roundCount", g.rounds().size());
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
            List<BuzzRef> buzzes = new ArrayList<>();
            for (Object bo : list(rm.get("buzzes"))) {
                Map<String, Object> bm = (Map<String, Object>) bo;
                buzzes.add(new BuzzRef(str(bm.get("username")), str(bm.get("displayName")),
                        intVal(bm.get("rank")), dbl(bm.get("reactionMs"))));
            }
            Map<String, Integer> scores = new LinkedHashMap<>();
            if (rm.get("scores") instanceof Map<?, ?> sm) {
                sm.forEach((k, v) -> scores.put(String.valueOf(k), intVal(v)));
            }
            rounds.add(new RoundRecord(intVal(rm.get("number")), longOrNull(rm.get("startedAt")),
                    longOrNull(rm.get("endedAt")), buzzes, scores));
        }
        Long started = longOrNull(m.get("startedAt"));
        return GameRecord.of(str(m.get("id")), started == null ? 0 : started, longOrNull(m.get("endedAt")),
                m.get("status") == null ? GameRecord.FINISHED : str(m.get("status")), players, rounds);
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

    private static double dbl(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    private static Long longOrNull(Object o) {
        return o instanceof Number n ? n.longValue() : null;
    }
}
