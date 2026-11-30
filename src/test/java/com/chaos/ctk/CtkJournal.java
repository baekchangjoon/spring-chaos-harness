package com.chaos.ctk;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Chaos Toolkit journal.json 해석. 가설이 실험 후 깨져도 status 는 "completed" 이고 깨졌는지는 별도 필드 deviated 에
 * 있다(실측 1.21.4). 둘을 합쳐 completed | deviated | failed | interrupted 로 낸다.
 */
public final class CtkJournal {

    private CtkJournal() {
    }

    public static String status(JsonNode j) {
        String s = j.path("status").asText("failed");
        if (s.isEmpty()) {
            return "failed";
        }
        return "completed".equals(s) && j.path("deviated").asBoolean(false) ? "deviated" : s;
    }

    public static boolean rolledBack(JsonNode j) {
        return j.path("rollbacks").size() > 0;
    }
}
