package com.chaos.report;

import com.chaos.config.CommandInjectorConfig;
import com.chaos.config.FaultCommandConfig;
import com.chaos.config.HarnessConfig;
import com.chaos.config.InjectorConfig;
import com.chaos.config.Wiring;
import com.chaos.injector.FaultInjector;
import com.chaos.injector.FaultKind;
import com.chaos.injector.Injectors;
import com.chaos.injector.Verification;
import com.chaos.plan.PlannedCell;
import com.chaos.plan.RunPlanner;
import com.chaos.plan.ScenarioId;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 리포트 실행 산출물 검사(REQ-059). 게이트 밖이며 위반이 있으면 verifyReport 가 실패한다.
 * 검사 범위는 계획 개정 1 I5·S-I11 대로 한정한다.
 */
public final class ReportVerifier {

    /** HttpProbe.Result.evidence 의 세 형태(접미 표식 허용). */
    static final Pattern EVIDENCE = Pattern.compile("^(status=\\d+ \\(\\d+ms, \\d+B\\)|무한 hang|연결 실패\\[).*");

    static final Set<ScenarioId> HTTP_EVIDENCE = EnumSet.of(
            ScenarioId.S0, ScenarioId.S1, ScenarioId.S1b, ScenarioId.S2, ScenarioId.S3, ScenarioId.S6, ScenarioId.S7,
            ScenarioId.S8, ScenarioId.R1, ScenarioId.R2);

    /** 자원 시도에서 컨테이너가 사망한 RED 셀의 증거(3단계 설계 5.3, REQ-124). 부하 접미는 없다. */
    static final Pattern DEATH_EVIDENCE = Pattern.compile("^컨테이너 사망\\((inject|verify|probe|final)\\)$");

    private ReportVerifier() {
    }

    public static List<String> verify(Path runDir, HarnessConfig cfg) {
        List<String> v = new ArrayList<>();
        if (!Files.exists(runDir.resolve("meta.json")) || !Files.exists(runDir.resolve("cells.jsonl"))) {
            return List.of("산출물 없음: " + runDir + " (chaosReport 를 먼저 실행한다)");
        }
        RunMeta meta = RunMetaIo.read(runDir);
        List<Cell> cells = readCells(runDir.resolve("cells.jsonl"));
        List<Journal.JournalEntry> journal = FileJournal.read(runDir.resolve("journal.jsonl"));

        // 1. skip 사유(REQ-023/060)
        for (String s : RunPlanner.skipped(cfg)) {
            if (!meta.skipped().contains(s)) {
                v.add("meta.skipped 에 생략 사유 없음: " + s);
            }
        }

        // 2. 계획된 셀이 모두 이번 실행에 있다(REQ-022/030)
        Map<String, Cell> byKey = new HashMap<>();
        cells.forEach(c -> byKey.put(c.key(), c));
        for (PlannedCell pc : RunPlanner.cells(cfg)) {
            if (!byKey.containsKey(pc.key())) {
                v.add((pc.wiring() == Wiring.DIRECT && pc.scenario().viaSpi() ? "direct 셀 누락: " : "계획된 셀 누락: ")
                        + pc.key());
            }
        }

        Map<String, FaultInjector> injectors = new HashMap<>();
        for (String name : cfg.injectors().keySet()) {
            injectors.put(name, Injectors.create(name, cfg));
        }

        for (Cell c : cells) {
            boolean judged = c.verdict() == Verdict.PASS || c.verdict() == Verdict.RED;
            // 3. 지원/미지원과 N/S 의 일치(REQ-027) — 지원 집합은 셀 도메인의 대상으로 계산한다(REQ-152)
            v.addAll(supportViolations(c, injectors.get(c.injector())));
            // 4. 근거 형식(REQ-028·124) — HttpProbe 근거를 쓰는 시나리오의 판정 셀만
            evidenceViolation(c).ifPresent(v::add);
            // 5. 원복 확인(REQ-036·081) — 실제 주입이 일어난 판정 SPI 셀. 셀 키 전체와 시도 수로 매칭한다
            if (judged && c.scenario().viaSpi() && cfg.injectors().containsKey(c.injector())) {
                v.addAll(journalViolations(c, journal, cfg.injectors().get(c.injector())));
            }
            // 6. 출처(REQ-038)
            for (String f : new String[]{c.runId(), c.injector(), c.imageId(), c.sourceRev(), c.harnessSha(), c.timestamp()}) {
                if (f == null || f.isBlank()) {
                    v.add("출처 필드 누락: " + c.key());
                    break;
                }
            }
        }

        // 9. 셀 저장소 교차 확인: 이번 실행 셀(키별 마지막 기록)이 설정의 저장소에 같은 runId·verdict 로 병합돼 있다
        v.addAll(storeViolations(cfg, List.copyOf(byKey.values())));

        // 8. 비교 실행 검사(REQ-075) — 이번 runId 의 계획 셀만
        if (cfg.report().isCompare()) {
            v.addAll(compareViolations(cfg, meta, cells));
        }

        // 7. 쓰인 설정 주입기의 저널 요약(REQ-042) — gap 리포트를 렌더링하는 설정에서만
        if (!cfg.report().gapReport()) {
            return v;
        }
        Set<String> used = new HashSet<>();
        cells.forEach(c -> {
            if (cfg.injectors().containsKey(c.injector())) {
                used.add(c.injector());
            }
        });
        for (String inj : used) {
            if (!Files.exists(cfg.root().resolve("docs/injector-journal/" + inj + ".md"))) {
                v.add("저널 요약 없음: docs/injector-journal/" + inj + ".md");
            }
        }
        return v;
    }

    /**
     * 지원/미지원과 N/S 의 일치(REQ-027). 지원 집합은 셀 도메인의 장애 대상으로 계산한다 — SERVICE 셀은
     * supported(SERVICE), DB 셀은 supported(DB)(3단계 설계 5.10, REQ-152). 설정 밖 주입기(jdbc-side 등)는 검사하지 않는다.
     */
    static List<String> supportViolations(Cell c, FaultInjector inj) {
        Optional<FaultKind> need = c.scenario().requiredFault();
        if (need.isEmpty() || inj == null || !c.domain().viaSpi()) {
            return List.of();
        }
        boolean isSupported = inj.supported(c.domain().dependency()).contains(need.get());
        if (isSupported && c.verdict() == Verdict.NS) {
            return List.of("지원하는 장애인데 N/S: " + c.key());
        }
        if (!isSupported && c.verdict() != Verdict.NS) {
            return List.of("미지원 장애인데 N/S 가 아님(" + c.scenario().id() + "): " + c.key());
        }
        return List.of();
    }

    /**
     * 판정 셀(PASS·RED)의 근거 형식(REQ-028·124). HTTP 형식(접미 표식·관측 부하 허용)이거나, RED 셀이면
     * 컨테이너 사망(&lt;단계&gt;) 형식이어야 한다.
     */
    static Optional<String> evidenceViolation(Cell c) {
        boolean judged = c.verdict() == Verdict.PASS || c.verdict() == Verdict.RED;
        if (!judged || !HTTP_EVIDENCE.contains(c.scenario())) {
            return Optional.empty();
        }
        String ev = c.evidence() == null ? "" : c.evidence();
        if (EVIDENCE.matcher(ev).matches()
                || (c.verdict() == Verdict.RED && DEATH_EVIDENCE.matcher(ev).matches())) {
            return Optional.empty();
        }
        return Optional.of("근거 형식 불일치: " + c.key() + " → " + ev);
    }

    /** 이번 실행 셀마다 저장소의 같은 키 셀이 같은 runId·verdict 인지 본다(병합 누락·덮어쓰기 검출). */
    static List<String> storeViolations(HarnessConfig cfg, List<Cell> cells) {
        Path file = cfg.root().resolve(cfg.report().cellStore());
        if (cells.isEmpty()) {
            return List.of();
        }
        if (!Files.exists(file)) {
            return List.of("셀 저장소 없음: " + cfg.report().cellStore());
        }
        Map<String, Cell> store = new HashMap<>();
        CellStore.load(file).cells().forEach(c -> store.put(c.key(), c));
        List<String> v = new ArrayList<>();
        for (Cell c : cells) {
            Cell s = store.get(c.key());
            if (s == null || !c.runId().equals(s.runId()) || c.verdict() != s.verdict()) {
                v.add("셀 저장소에 이번 실행 셀이 병합돼 있지 않음: " + c.key()
                        + (s == null ? "" : " (저장소 runId " + s.runId() + ", verdict " + s.verdict() + ")"));
            }
        }
        return v;
    }

    /** 셀 키 전체(주입기·대상·시나리오 + 도메인·배선)로 매칭되는 source=report 행. 1단계 행(도메인·배선 null)도 매칭한다. */
    static List<Journal.JournalEntry> rowsFor(Cell c, List<Journal.JournalEntry> journal) {
        return journal.stream()
                .filter(j -> "report".equals(j.source()) && c.injector().equals(j.injector())
                        && c.service().equals(j.target()) && c.scenario().id().equals(j.scenarioId())
                        && (j.domain() == null || j.domain().equals(c.domain().name()))
                        && (j.wiring() == null || j.wiring().equals(c.wiring().display())))
                .toList();
    }

    /** 행 없음, 판정 시도보다 행이 적음, verifyClean 이 허용값이 아님을 위반으로 낸다(REQ-081). */
    static List<String> journalViolations(Cell c, List<Journal.JournalEntry> journal, InjectorConfig ic) {
        List<String> v = new ArrayList<>();
        List<Journal.JournalEntry> rows = rowsFor(c, journal);
        if (rows.isEmpty()) {
            v.add("저널에 verifyClean 기록 없음: " + c.key());
            return v;
        }
        if (c.attempts() != null) {
            long judged = c.attempts().stream()
                    .filter(a -> a.verdict() == Verdict.PASS || a.verdict() == Verdict.RED).count();
            if (rows.size() < judged) {
                v.add("저널 행 부족(" + rows.size() + " < 판정 시도 " + judged + "): " + c.key());
            }
        }
        FaultKind need = c.scenario().requiredFault().orElse(null);
        for (Journal.JournalEntry j : rows) {
            if (!cleanOk(j.verifyClean(), ic, need)) {
                v.add("verifyClean 이 허용값이 아님(" + j.verifyClean() + ", 시도 " + j.attempt() + "): " + c.key());
                break;
            }
        }
        return v;
    }

    /**
     * 비교 실행 검사(REQ-075): ① 계획 키가 이번 runId 로 저장소에 있다 ② 이번 셀·시도에 INVALID 가 없다
     * ③ 측정 셀(SPI·S0, NS 제외)의 attempts 수 = 반복 수 ④ 저널 사본이 있다 ⑤ CTK 결과.
     */
    static List<String> compareViolations(HarnessConfig cfg, RunMeta meta, List<Cell> cells) {
        List<String> v = new ArrayList<>();
        Path root = cfg.root();
        Map<String, Cell> store = new HashMap<>();
        CellStore.load(root.resolve(cfg.report().cellStore())).cells().forEach(c -> store.put(c.key(), c));
        Map<String, Integer> repeat = new HashMap<>();
        for (com.chaos.plan.RunUnit u : RunPlanner.plan(cfg)) {
            for (ScenarioId s : u.scenarios()) {
                repeat.put(RunPlanner.cellOf(u, s).key(), u.repeatOf(s));
            }
        }
        for (PlannedCell pc : RunPlanner.cells(cfg)) {
            Cell c = store.get(pc.key());
            if (c == null || !meta.runId().equals(c.runId())) {
                v.add("비교 저장소에 이번 실행 셀 없음: " + pc.key());
            }
        }
        for (Cell c : cells) {
            if (c.verdict() == Verdict.INVALID) {
                v.add("비교 실행에 INVALID 셀: " + c.key() + " → " + c.evidence());
            }
            if (c.attempts() != null && c.attempts().stream().anyMatch(a -> a.verdict() == Verdict.INVALID)) {
                v.add("비교 실행에 INVALID 시도: " + c.key());
            }
            boolean measured = c.scenario().viaSpi() || c.scenario() == ScenarioId.S0;
            if (measured && c.verdict() != Verdict.NS && c.verdict() != Verdict.INVALID) {
                int n = repeat.getOrDefault(c.key(), 1);
                int got = c.attempts() == null ? 0 : c.attempts().size();
                if (got != n) {
                    v.add("attempts 수 불일치(" + got + " ≠ 반복 " + n + "): " + c.key());
                }
            }
        }
        if (cfg.report().keepJournals()
                && !Files.exists(root.resolve("docs/reports/compare-journals/" + meta.runId() + ".jsonl"))) {
            v.add("저널 사본 없음: docs/reports/compare-journals/" + meta.runId() + ".jsonl");
        }
        if (com.chaos.ctk.CtkConditions.applies(cfg)) {
            v.addAll(ctkViolations(root, meta.runId()));
        }
        return v;
    }

    /** CTK 결과(REQ-097): 이번 runId, 기대 실험 3개, 모두 잔존 clean. */
    static List<String> ctkViolations(Path root, String runId) {
        List<String> v = new ArrayList<>();
        Path f = root.resolve("docs/reports/ctk-results.json");
        if (!Files.exists(f)) {
            v.add("CTK 결과 없음: " + f);
            return v;
        }
        CtkResults r;
        try {
            r = CellStore.MAPPER.readValue(f.toFile(), CtkResults.class);
        } catch (java.io.IOException e) {
            v.add("CTK 결과를 읽을 수 없다: " + e.getMessage());
            return v;
        }
        if (!runId.equals(r.runId())) {
            v.add("CTK 결과 runId 가 이번 실행이 아님: " + r.runId() + " ≠ " + runId);
        }
        List<String> names = r.experiments() == null ? List.of()
                : r.experiments().stream().map(CtkResults.Experiment::name).toList();
        if (!new HashSet<>(names).equals(new HashSet<>(CtkResults.EXPECTED))) {
            v.add("CTK 실험 3개가 아님: " + names);
        }
        if (r.experiments() != null) {
            r.experiments().stream().filter(x -> !"clean".equals(x.residual()))
                    .forEach(x -> v.add("CTK 실험 후 장애 잔존: " + x.name() + " residual=" + x.residual()));
        }
        return v;
    }

    /** toxiproxy 는 INACTIVE 만, command 는 verify 없는 항목에 한해 UNVERIFIED 도 허용(S-I11). */
    private static boolean cleanOk(Verification vc, InjectorConfig ic, FaultKind kind) {
        if (vc == Verification.INACTIVE) {
            return true;
        }
        if (vc == Verification.UNVERIFIED && ic instanceof CommandInjectorConfig cmd && kind != null) {
            return cmd.faults().getOrDefault(kind, Optional.empty()).map(FaultCommandConfig::verify).isEmpty();
        }
        return false;
    }

    static List<Cell> readCells(Path jsonl) {
        List<Cell> out = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(jsonl)) {
                if (!line.isBlank()) {
                    out.add(CellStore.MAPPER.readValue(line, Cell.class));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}
