package com.chaos.report;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 기준선 스냅샷과 현재 셀을 키 단위로 비교한다(REQ-041). */
public final class ChangeClassifier {

    private ChangeClassifier() {
    }

    /**
     * @param baseline     불변 기준선 셀(키 → 셀)
     * @param current      이번까지의 실행 셀(기준선 이관분 제외)
     * @param plannedKeys  현재 설정이 계획한 키(미실행과 사라짐을 가른다)
     */
    public static Map<String, Change> classify(Map<String, Cell> baseline, Map<String, Cell> current,
                                               Set<String> plannedKeys) {
        Map<String, Change> out = new LinkedHashMap<>();
        baseline.forEach((k, b) -> {
            Cell c = current.get(k);
            if (c == null) {
                out.put(k, plannedKeys.contains(k) ? Change.NOT_RUN : Change.GONE);
            } else {
                out.put(k, transition(b.verdict(), c.verdict()));
            }
        });
        current.forEach((k, c) -> out.putIfAbsent(k, Change.NEW));
        return out;
    }

    static Change transition(Verdict b, Verdict c) {
        if (c == Verdict.INVALID) {
            return Change.UNJUDGEABLE_INVALID;
        }
        if (b == Verdict.NA) {
            return c == Verdict.NA ? Change.KEPT_NA : Change.CHANGED;
        }
        if (b == Verdict.PASS || b == Verdict.RED) {
            return switch (c) {
                case PASS -> b == Verdict.PASS ? Change.KEPT_PASS : Change.RESOLVED;
                case RED -> b == Verdict.RED ? Change.KEPT_RED : Change.NEW_RED;
                case NS -> Change.UNJUDGEABLE_NS;
                case NA -> Change.UNJUDGEABLE_NA;
                case INVALID -> Change.UNJUDGEABLE_INVALID;
            };
        }
        return b == c ? Change.KEPT_NA : Change.CHANGED; // 기준선에 NS/INVALID 는 없지만 방어적으로
    }
}
