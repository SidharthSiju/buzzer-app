package com.buzzer.score;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One round of a scoring game: a set of questions. The scorer marks it finished when the round is
 * done, and its totals are shown from then on.
 *
 * @param number    1, 2, 3 ... in play order
 * @param finished  true once the scorer pressed "Finish round"
 * @param questions the round's questions, in order
 * @param totals    username -> points over this round's questions (computed)
 */
public record RoundRecord(int number, boolean finished, List<QuestionRecord> questions, Map<String, Integer> totals) {

    public RoundRecord {
        questions = questions == null ? List.of() : List.copyOf(questions);
        totals = sum(questions);
    }

    public static RoundRecord of(int number, boolean finished, List<QuestionRecord> questions) {
        return new RoundRecord(number, finished, questions, null);
    }

    private static Map<String, Integer> sum(List<QuestionRecord> questions) {
        Map<String, Integer> t = new LinkedHashMap<>();
        for (QuestionRecord q : questions) {
            q.scores().forEach((user, pts) -> t.merge(user, pts == null ? 0 : pts, Integer::sum));
        }
        return t;
    }
}
