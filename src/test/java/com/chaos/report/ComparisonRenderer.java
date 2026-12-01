package com.chaos.report;

import com.chaos.config.Wiring;
import com.chaos.injector.Verification;
import com.chaos.injector.VerifyMode;
import com.chaos.plan.ScenarioId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 비교 매트릭스(docs/tool-comparison/matrix.md, 설계 6.7, REQ-095). 순수 함수 — 같은 입력이면 같은 바이트.
 * 표 1 주입기 개요, 표 2 실측 매트릭스, 표 3 주입 운영 지표, 표 4 Chaos Toolkit 대조.
 */
public final class ComparisonRenderer {

    /**
     * 열 순서(2단계 설계 6.1 표 순서, 이어서 3단계 설계 5.5 자원 도구 순서 — 기준 도구 shell-stress 먼저).
     * 목록 밖 주입기는 이름순으로 뒤에 붙는다.
     */
    static final List<String> ORDER = List.of("toxiproxy", "netem", "pumba", "chaosblade-net", "chaosblade-jvm", "cm4sb",
            "docker-pause", "shell-stress", "chaosblade-res", "stress-ng", "pumba-stress");

    /** CTK 실험 ↔ 대조 하니스 셀 키. */
    static final Map<String, String> CTK_CELL = Map.of(
            "s2-cm4sb-latency", "cm4sb|direct|DB|petclinic|S2",
            "s7-cm4sb-error", "cm4sb|direct|DB|petclinic|S7",
            "s1-toxiproxy-down", "toxiproxy|proxied|DB|petclinic|S1");

    private ComparisonRenderer() {
    }

    record Col(String injector, Wiring wiring) {
        String title() {
            return injector + " (" + wiring.display() + ")";
        }
    }

    public static String render(List<Cell> cells, Map<String, List<Journal.JournalEntry>> journalsByRun,
                                List<InjectorInfo> injectors, CtkResults ctk, List<String> missingRuns) {
        Map<String, InjectorInfo> info = new TreeMap<>();
        injectors.forEach(i -> info.putIfAbsent(i.name(), i));
        StringBuilder md = new StringBuilder();
        md.append("# 장애주입 도구 비교 매트릭스\n\n");
        md.append("> 생성물이다 — 직접 고치지 않는다. 다시 만들기: `./gradlew renderComparison -Pchaos.config=config/compare-petclinic.yaml`.\n");
        md.append("> 입력: `docs/reports/compare-cells.json`, `docs/reports/compare-journals/`, `config/compare-*.yaml`, `docs/reports/ctk-results.json`.\n");
        md.append("> 해석과 선택 기준은 [selection-guide.md](selection-guide.md), 도구별 사용 특이 사항은 [usage-notes.md](usage-notes.md).\n\n");

        table1(md, injectors);
        List<Col> cols = columns(cells);
        table2(md, cells, cols, info);
        table3(md, cells, journalsByRun, cols, missingRuns);
        table4(md, cells, ctk);
        return md.toString();
    }

    private static int order(String injector) {
        int i = ORDER.indexOf(injector);
        return i < 0 ? ORDER.size() : i;
    }

    private static List<Col> columns(List<Cell> cells) {
        return cells.stream().map(c -> new Col(c.injector(), c.wiring())).distinct()
                .sorted(Comparator.comparingInt((Col c) -> order(c.injector())).thenComparing(Col::injector)
                        .thenComparing(c -> c.wiring().display()))
                .toList();
    }

    /** 표 1 은 (설정 파일, 주입기)마다 한 행이다 — 같은 이름 주입기도 설정마다 버전·unit 이 다르다(REQ-138). */
    private static void table1(StringBuilder md, List<InjectorInfo> injectors) {
        md.append("## 표 1. 주입기 개요\n\n");
        md.append("| 주입기 | 설정 | 도구 | 버전 | 주입 지점 | 주입 단위 | 확인 방식 | 지원 FaultKind |\n");
        md.append("|---|---|---|---|---|---|---|---|\n");
        injectors.stream().distinct()
                .sorted(Comparator.comparingInt((InjectorInfo i) -> order(i.name())).thenComparing(InjectorInfo::name)
                        .thenComparing(i -> i.config() == null ? "" : i.config()))
                .forEach(i -> md.append("| ").append(i.name()).append(" | ").append(i.config() == null ? "-" : i.config())
                        .append(" | ").append(i.tool()).append(" | ")
                        .append(i.version()).append(" | ").append(i.point()).append(" | ").append(esc(i.unit()))
                        .append(" | ").append(i.mode().yaml()).append(" | ")
                        .append(i.supported().stream().map(Enum::name).sorted().collect(Collectors.joining(", ")))
                        .append(" |\n"));
        md.append('\n');
    }

    private static void table2(StringBuilder md, List<Cell> cells, List<Col> cols, Map<String, InjectorInfo> info) {
        md.append("## 표 2. 실측 매트릭스\n\n");
        md.append("값: `verdict [일치 시도/전체] · 상태 · 응답 시간`(S4 는 응답 수·최대 시간, S5 는 복귀 여부). ")
                .append("표식: ⚠ 흔들림(시도마다 결과·상태가 다름), ⏱ 경계(응답 시간이 판정 프로브 타임아웃의 90% 이상), ")
                .append("ⓢ 자기 보고(주입 확인을 도구 응답으로만 함), † 같은 규칙(netem 의 S1·S3 는 같은 iptables 규칙).\n\n");
        md.append("| 도메인 | 대상 | 시나리오 |");
        cols.forEach(c -> md.append(' ').append(c.title()).append(" |"));
        md.append('\n').append("|---|---|---|");
        cols.forEach(c -> md.append("---|"));
        md.append('\n');
        Map<String, Cell> byKey = new LinkedHashMap<>();
        cells.forEach(c -> byKey.put(c.key(), c));
        record Row(String domain, String service, ScenarioId s) {
        }
        List<Row> rows = cells.stream().map(c -> new Row(c.domain().name(), c.service(), c.scenario())).distinct()
                .sorted(Comparator.comparing(Row::domain).thenComparing(Row::service).thenComparing(r -> r.s().ordinal()))
                .toList();
        for (Row r : rows) {
            md.append("| ").append(r.domain()).append(" | ").append(r.service()).append(" | ").append(r.s().label())
                    .append(" |");
            for (Col c : cols) {
                Cell cell = byKey.get(c.injector() + "|" + c.wiring().display() + "|" + r.domain() + "|" + r.service()
                        + "|" + r.s().id());
                InjectorInfo ii = info.get(c.injector());
                md.append(' ').append(cell == null ? "—" : value(cell, ii)).append(" |");
            }
            md.append('\n');
        }
        md.append('\n');
    }

    static String value(Cell c, InjectorInfo info) {
        if (c.verdict() == Verdict.NS) {
            return "NS";
        }
        StringBuilder v = new StringBuilder(c.verdict().name());
        List<Attempt> a = c.attempts();
        if (a != null && !a.isEmpty()) {
            long agree = a.stream().filter(x -> x.verdict() == c.verdict()).count();
            v.append(" [").append(agree).append('/').append(a.size()).append(']');
            Attempt first = a.get(0);
            if (first.responded() != null) {
                v.append(" · 응답 ").append(a.stream().map(x -> x.responded() + "/" + x.total()).distinct()
                        .collect(Collectors.joining(","))).append(" · 최대 ").append(range(a.stream().map(Attempt::maxMs).toList()));
            } else if (first.recovered() != null) {
                v.append(" · ").append(a.stream().map(x -> x.recovered() ? "복귀" : "미복귀").distinct()
                        .collect(Collectors.joining("/")));
            } else if (first.status() != null) {
                v.append(" · ").append(a.stream().map(Attempt::status).distinct().collect(Collectors.joining("/")));
                List<Long> el = a.stream().map(Attempt::elapsedMs).filter(Objects::nonNull).toList();
                if (!el.isEmpty()) {
                    v.append(" · ").append(range(el));
                }
            }
            if (Boolean.TRUE.equals(c.flaky())) {
                v.append(" ⚠");
            }
            if (a.stream().anyMatch(Attempt::boundary)) {
                v.append(" ⏱");
            }
        } else {
            v.append(" · ").append(esc(shorten(c.evidence())));
        }
        if (info != null && info.mode() == VerifyMode.SELF_REPORTED) {
            v.append(" ⓢ");
        }
        if ("netem".equals(c.injector()) && (c.scenario() == ScenarioId.S1 || c.scenario() == ScenarioId.S3)) {
            v.append(" †");
        }
        return v.toString();
    }

    private static String range(List<Long> ms) {
        long min = ms.stream().mapToLong(Long::longValue).min().orElse(0);
        long max = ms.stream().mapToLong(Long::longValue).max().orElse(0);
        return min == max ? min + "ms" : min + "~" + max + "ms";
    }

    private static String shorten(String s) {
        return s == null ? "" : s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("|", "\\|");
    }

    private static void table3(StringBuilder md, List<Cell> cells, Map<String, List<Journal.JournalEntry>> journals,
                               List<Col> cols, List<String> missingRuns) {
        md.append("## 표 3. 주입 운영 지표\n\n");
        md.append("단위 ms, `최소 / 중앙값 / 최대`. command 주입기 수치에는 어댑터 오버헤드(일회성 `docker run` 등)가 포함된다 — ")
                .append("도구 자체의 반응 속도로 읽지 않는다. 준비는 prepare 훅(attach, 사이드카 생성).\n\n");
        md.append("| 주입기 | 준비 | 주입 | 원복 | 주입 확인(ACTIVE/UNVERIFIED/INACTIVE) | 원복 확인 실패 | 주입 행 수 |\n");
        md.append("|---|---|---|---|---|---|---|\n");
        List<String> names = cols.stream().map(Col::injector).distinct().toList();
        for (String inj : names) {
            List<String> runs = cells.stream().filter(c -> c.injector().equals(inj)).map(Cell::runId).distinct().sorted()
                    .toList();
            List<Journal.JournalEntry> rows = new ArrayList<>();
            runs.forEach(r -> rows.addAll(journals.getOrDefault(r, List.of())));
            List<Journal.JournalEntry> mine = rows.stream().filter(e -> inj.equals(e.injector())).toList();
            List<Journal.JournalEntry> rep = mine.stream().filter(e -> "report".equals(e.source())).toList();
            List<Journal.JournalEntry> prep = mine.stream().filter(e -> "prepare".equals(e.source())).toList();
            md.append("| ").append(inj).append(" | ").append(stats(prep.stream().map(Journal.JournalEntry::injectMs).toList()))
                    .append(" | ").append(stats(rep.stream().map(Journal.JournalEntry::injectMs).toList()))
                    .append(" | ").append(stats(rep.stream().filter(e -> e.recoverMs() > 0).map(Journal.JournalEntry::recoverMs).toList()))
                    .append(" | ").append(count(rep, Verification.ACTIVE)).append('/').append(count(rep, Verification.UNVERIFIED))
                    .append('/').append(count(rep, Verification.INACTIVE))
                    .append(" | ").append(rep.stream().filter(e -> e.verifyClean() == Verification.ACTIVE).count())
                    .append(" | ").append(rep.size()).append(" |\n");
        }
        if (!missingRuns.isEmpty()) {
            md.append("\n저널 사본이 없어 표 3에서 빠진 실행: ").append(String.join(", ", missingRuns.stream().sorted().toList()))
                    .append('\n');
        }
        md.append('\n');
    }

    private static long count(List<Journal.JournalEntry> rows, Verification v) {
        return rows.stream().filter(e -> e.verifyActive() == v).count();
    }

    static String stats(List<Long> xs) {
        if (xs.isEmpty()) {
            return "—";
        }
        List<Long> s = xs.stream().sorted().toList();
        long med = s.get((s.size() - 1) / 2);
        return s.get(0) + " / " + med + " / " + s.get(s.size() - 1);
    }

    private static void table4(StringBuilder md, List<Cell> cells, CtkResults ctk) {
        md.append("## 표 4. Chaos Toolkit 대조\n\n");
        if (ctk == null || ctk.experiments() == null) {
            md.append("CTK 결과 없음(`docs/reports/ctk-results.json`).\n");
            return;
        }
        Map<String, Cell> byKey = new LinkedHashMap<>();
        cells.forEach(c -> byKey.put(c.key(), c));
        md.append("CTK 실행: `").append(ctk.runId()).append("`\n\n");
        md.append("| 실험 | CTK 상태 | 소요(ms) | 롤백 | 실험 후 잔존 | 대조 하니스 셀 | 하니스 verdict |\n");
        md.append("|---|---|---|---|---|---|---|\n");
        ctk.experiments().stream().sorted(Comparator.comparing(CtkResults.Experiment::name)).forEach(e -> {
            String key = CTK_CELL.getOrDefault(e.name(), "-");
            Cell c = byKey.get(key);
            md.append("| ").append(e.name()).append(" | ").append(e.status()).append(" | ").append(e.durationMs())
                    .append(" | ").append(e.rolledBack() ? "실행" : "안 함").append(" | ").append(e.residual())
                    .append(" | `").append(key).append("` | ").append(c == null ? "—" : c.verdict().name()).append(" |\n");
        });
        md.append("\n해석 규칙(고정 문구):\n\n")
                .append("- CTK 의 가설은 \"판정 요청이 200\" 하나다. `deviated` 는 장애가 사용자 응답에 보였다는 뜻이고, 하니스의 ")
                .append("최소/이상 기준(유한 시간 응답 / 503 명시적 degrade)과 표현력이 다르다. 두 판정은 같은 축이 아니다.\n")
                .append("- `s1-toxiproxy-down` 은 `-cm4sb` 변형 이미지 위에서 돌고, 대조 셀은 기본 이미지다. 두 이미지의 무장애 응답 ")
                .append("차이는 표 2의 S0 행으로 함께 본다.\n")
                .append("- CTK 는 HTTP 프로바이더만 쓴다(docker.sock 없음). 장애 자체는 CM4SB·Toxiproxy 가 만든다.\n");
    }
}
