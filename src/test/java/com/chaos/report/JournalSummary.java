package com.chaos.report;

import com.chaos.injector.FaultKind;
import com.chaos.injector.Verification;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * docs/injector-journal/&lt;injector&gt;.md 요약. 리포트 실행분(source=report)만 집계한다(REQ-042).
 * 도구 비교에서 "사용 과정 특이 사항" 중 자동 수집 가능한 부분의 원천이다.
 */
public final class JournalSummary {

    private JournalSummary() {
    }

    public static String render(String injector, InjectorMeta meta, List<Journal.JournalEntry> all, String runId) {
        List<Journal.JournalEntry> es = all.stream()
                .filter(e -> "report".equals(e.source()) && injector.equals(e.injector())).toList();
        StringBuilder sb = new StringBuilder();
        sb.append("# 주입기 저널 요약: ").append(injector).append("\n\n");
        sb.append("> 자동 생성(REQ-042) — 원자료 `build/chaos/").append(runId).append("/journal.jsonl`. 리포트 실행분만 집계한다.\n\n");
        if (meta != null) {
            sb.append("- 주입 지점: `").append(meta.point()).append("`\n");
            sb.append("- 추가 권한(cap): ").append(list(meta.caps())).append('\n');
            sb.append("- 추가 컨테이너: ").append(list(meta.sidecars())).append('\n');
            sb.append("- 서비스 env 기여: ").append(list(meta.env())).append("\n\n");
        }
        sb.append("| FaultKind | 건수 | 주입 p50(ms) | 주입 p95(ms) | 복구 p50(ms) | 복구 p95(ms) | 실패 | INVALID | 원복 미확인 |\n");
        sb.append("|---|---|---|---|---|---|---|---|---|\n");
        Map<FaultKind, List<Journal.JournalEntry>> byKind = new EnumMap<>(FaultKind.class);
        es.forEach(e -> byKind.computeIfAbsent(e.kind(), k -> new ArrayList<>()).add(e));
        byKind.forEach((k, l) -> sb.append("| ").append(k)
                .append(" | ").append(l.size())
                .append(" | ").append(pct(l, Journal.JournalEntry::injectMs, 0.50))
                .append(" | ").append(pct(l, Journal.JournalEntry::injectMs, 0.95))
                .append(" | ").append(pct(l, Journal.JournalEntry::recoverMs, 0.50))
                .append(" | ").append(pct(l, Journal.JournalEntry::recoverMs, 0.95))
                .append(" | ").append(l.stream().filter(e -> e.error() != null).count())
                .append(" | ").append(l.stream().filter(JournalSummary::invalid).count())
                .append(" | ").append(l.stream().filter(e -> e.verifyClean() == Verification.UNVERIFIED).count())
                .append(" |\n"));
        long failures = es.stream().filter(e -> e.error() != null).count();
        sb.append("\n실패 합계: ").append(failures).append('\n');
        sb.append("INVALID 합계: ").append(es.stream().filter(JournalSummary::invalid).count()).append('\n');
        es.stream().filter(e -> e.error() != null)
                .collect(Collectors.groupingBy(Journal.JournalEntry::error, LinkedHashMap::new, Collectors.counting()))
                .entrySet().stream().max(Map.Entry.comparingByValue())
                .ifPresent(top -> sb.append("대표 사유: ").append(top.getKey()).append(" (").append(top.getValue())
                        .append("건)\n"));
        return sb.toString();
    }

    /**
     * 셀이 INVALID 로 끝난 주입: 주입이 확인되지 않았다(verifyActive 없음 = 주입·확인 중 예외, 또는 INACTIVE).
     * 원복 실패(restore failed)는 측정 셀을 유지하므로 여기에 들지 않는다.
     */
    static boolean invalid(Journal.JournalEntry e) {
        return e.verifyActive() == null || e.verifyActive() == Verification.INACTIVE;
    }

    private static String list(List<String> l) {
        return l == null || l.isEmpty() ? "없음" : String.join(", ", l);
    }

    /** nearest-rank 백분위. */
    static long pct(List<Journal.JournalEntry> l, Function<Journal.JournalEntry, Long> f, double p) {
        List<Long> v = new ArrayList<>(l.stream().map(f).toList());
        Collections.sort(v);
        int idx = (int) Math.ceil(p * v.size()) - 1;
        return v.get(Math.max(0, Math.min(idx, v.size() - 1)));
    }
}
