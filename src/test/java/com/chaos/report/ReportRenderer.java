package com.chaos.report;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 병합 저장소 → docs/resilience-gap-report.md. Markdown 은 산출물일 뿐 다시 파싱하지 않는다(REQ-039).
 */
public final class ReportRenderer {

    private ReportRenderer() {
    }

    private static final Comparator<Cell> ORDER = Comparator
            .comparing((Cell c) -> c.domain().ordinal())
            .thenComparing(Cell::service)
            .thenComparing(c -> c.scenario().ordinal())
            .thenComparing(Cell::injector)
            .thenComparing(c -> c.wiring().ordinal());

    public static String render(CellStore store, Set<String> currentTargets, Map<String, Cell> baseline,
                                Set<String> plannedKeys, RunMeta meta, Optional<String> notes) {
        List<Cell> all = store.cells();
        List<Cell> visible = all.stream().filter(c -> currentTargets.contains(c.service())).sorted(ORDER).toList();
        long hidden = all.size() - visible.size();

        StringBuilder sb = new StringBuilder();
        sb.append("# 복원력 격차 리포트 (resilience gap report)\n\n");
        sb.append("> 자동 생성 — 원본은 `docs/reports/gap-cells.json`. 이 파일을 직접 고치지 않는다.\n");
        sb.append("> `red` = 장애에 대한 서비스 대응 미비(발견), `pass` = 최소 합격 신호 충족, ")
          .append("`N/S` = 주입기 미지원, `N/A` = 대상에 비적용, `INVALID` = 하니스 측 문제로 판정 불가.\n");
        sb.append("> 최소 합격 = 유한 시간 내 응답(무한 hang 없음) + 복구 후 정상 복귀. 이상 = 503/degraded 등 명시적 대응.\n\n");
        sb.append("- 마지막 실행: `").append(meta.runId()).append("` · 설정 `").append(meta.configPath())
          .append("` · 하니스 `").append(meta.harnessSha()).append("`\n");
        for (String s : meta.skipped()) {
            sb.append("- 생략: ").append(s).append('\n');
        }
        sb.append('\n');
        sb.append("| 주입기 | 배선 | 도메인 | 서비스 | 시나리오 | verdict | 최소신호 | 이상신호 | 근거 | 실행 |\n");
        sb.append("|---|---|---|---|---|---|---|---|---|---|\n");
        for (Cell c : visible) {
            boolean judged = c.verdict() == Verdict.PASS || c.verdict() == Verdict.RED;
            sb.append("| ").append(c.injector())
              .append(" | ").append(c.wiring().display())
              .append(" | ").append(c.domain())
              .append(" | ").append(c.service())
              .append(" | ").append(c.label())
              .append(" | ").append(c.verdict().display())
              .append(" | ").append(judged ? (c.minMet() ? "✅" : "❌") : "—")
              .append(" | ").append(judged && c.idealMet() ? "✅" : "—")
              .append(" | ").append(escape(c.evidence()))
              .append(" | ").append(c.runId())
              .append(" |\n");
        }
        Map<Verdict, Long> totals = new EnumMap<>(Verdict.class);
        for (Verdict v : Verdict.values()) {
            totals.put(v, visible.stream().filter(c -> c.verdict() == v).count());
        }
        sb.append("\n합계: ").append(totals.entrySet().stream()
                .map(e -> e.getKey().display() + " " + e.getValue()).collect(Collectors.joining(" / ")))
          .append('\n');
        if (hidden > 0) {
            sb.append("숨긴 셀 ").append(hidden).append("개(설정 외 대상)\n");
        }

        sb.append("\n## 기준선 대비 변화\n\n");
        if (baseline.isEmpty()) {
            sb.append("기준선 없음.\n");
        } else {
            Map<String, Cell> base = filter(baseline, currentTargets);
            Map<String, Cell> current = new LinkedHashMap<>();
            visible.stream().filter(c -> !c.isBaseline()).forEach(c -> current.put(c.key(), c));
            Map<String, Change> changes = ChangeClassifier.classify(base, current, plannedKeys);
            Map<Change, Long> counts = new EnumMap<>(Change.class);
            changes.values().forEach(ch -> counts.merge(ch, 1L, Long::sum));
            Cell first = baseline.values().iterator().next();
            sb.append("기준선 `").append(first.runId()).append("`(").append(first.harnessSha()).append(") 대비: ").append(counts.entrySet().stream()
                    .map(e -> e.getKey().display() + " " + e.getValue()).collect(Collectors.joining(" / ")))
              .append("\n\n");
            sb.append("| 도메인 | 서비스 | 시나리오 | 주입기 | 배선 | 기준선 | 현재 | 분류 |\n");
            sb.append("|---|---|---|---|---|---|---|---|\n");
            changes.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey(Comparator.comparing(k -> sortKey(k, base, current))))
                    .forEach(e -> {
                        Cell b = base.get(e.getKey());
                        Cell c = current.get(e.getKey());
                        Cell any = c != null ? c : b;
                        sb.append("| ").append(any.domain()).append(" | ").append(any.service())
                          .append(" | ").append(any.scenario().id()).append(" | ").append(any.injector())
                          .append(" | ").append(any.wiring().display())
                          .append(" | ").append(b == null ? "—" : b.verdict().display())
                          .append(" | ").append(c == null ? "—" : c.verdict().display())
                          .append(" | ").append(e.getValue().display()).append(" |\n");
                    });
        }
        notes.filter(n -> !n.isBlank()).ifPresent(n -> sb.append("\n## 메모\n\n").append(n.strip()).append('\n'));
        return sb.toString();
    }

    private static String sortKey(String key, Map<String, Cell> base, Map<String, Cell> current) {
        Cell c = current.getOrDefault(key, base.get(key));
        return String.format("%02d|%s|%02d|%s", c.domain().ordinal(), c.service(), c.scenario().ordinal(), c.injector());
    }

    private static Map<String, Cell> filter(Map<String, Cell> m, Set<String> targets) {
        Map<String, Cell> out = new LinkedHashMap<>();
        m.forEach((k, v) -> {
            if (targets.contains(v.service())) {
                out.put(k, v);
            }
        });
        return out;
    }

    static String escape(String s) {
        return s == null ? "" : s.replace("|", "/").replace("\r", " ").replace("\n", " ");
    }
}
