package com.chaos.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.ConfigLoader;
import com.chaos.config.HarnessConfig;
import com.chaos.injector.Verification;
import com.chaos.plan.PlannedCell;
import com.chaos.plan.RunPlanner;
import com.chaos.plan.ScenarioId;
import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Unit
class ReportVerifierTest {

    static final Path REPO = Path.of(System.getProperty("user.dir")).toAbsolutePath();
    static final String RUN = "20261130-120000-abcd";

    @TempDir
    Path root;

    HarnessConfig cfg;
    Path runDir;

    /** 정상 산출물 한 벌(공개 설정 17셀). 각 테스트는 이걸 하나씩 망가뜨린다. */
    static final class Fixture {
        List<Cell> cells = new ArrayList<>();
        List<Journal.JournalEntry> journal = new ArrayList<>();
        RunMeta meta;
        boolean summaries = true;
    }

    Fixture ok() {
        Fixture f = new Fixture();
        for (PlannedCell pc : RunPlanner.cells(cfg)) {
            ScenarioId s = pc.scenario();
            boolean ns = s.viaSpi() && pc.injector().equals("docker-pause") && s != ScenarioId.S1b;
            Verdict v = ns ? Verdict.NS : Verdict.RED;
            String ev = ns ? "N/S: docker-pause 미지원" : switch (s) {
                case S4 -> "동시 15req, 응답 2/15, 최대 30000ms";
                case S5 -> "복구 후 status=200 복귀";
                case I1, I2, I3, I4 -> "프리즈 중 무응답, 해제 후 60s 내 복귀";
                default -> "무한 hang(>timeout, 무응답), baseline=200";
            };
            f.cells.add(new Cell(RUN, pc.injector(), pc.wiring(), pc.domain(), pc.service(), s, s.label(), v,
                    false, false, ev, "sha256:img", "rev1", "abc1234", "2026-11-30T12:00:00Z"));
            if (!ns && s.viaSpi()) {
                f.journal.add(new Journal.JournalEntry(RUN, "abc1234", pc.injector(), pc.service(), s.id(),
                        s.requiredFault().orElseThrow(), 5, 5, Verification.ACTIVE, Verification.INACTIVE, null, "report"));
            }
        }
        f.meta = new RunMeta(RUN, "config/ci-public.yaml", "abc1234", RunPlanner.skipped(cfg));
        return f;
    }

    void write(Fixture f) throws IOException {
        Files.createDirectories(runDir);
        StringBuilder cl = new StringBuilder();
        for (Cell c : f.cells) {
            cl.append(CellStore.MAPPER.writer().without(com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT)
                    .writeValueAsString(c)).append('\n');
        }
        Files.writeString(runDir.resolve("cells.jsonl"), cl);
        FileJournal j = new FileJournal(runDir.resolve("journal.jsonl"));
        f.journal.forEach(j::append);
        RunMetaIo.write(runDir, f.meta);
        // RunContext.finish 처럼 이번 실행 셀을 설정의 셀 저장소에 병합한다
        Path storeFile = root.resolve(cfg.report().cellStore());
        CellStore store = CellStore.load(storeFile);
        store.merge(f.cells);
        store.save(storeFile);
        if (f.summaries) {
            Files.createDirectories(root.resolve("docs/injector-journal"));
            for (String inj : List.of("toxiproxy", "docker-pause")) {
                Files.writeString(root.resolve("docs/injector-journal/" + inj + ".md"), "# " + inj);
            }
        }
    }

    List<String> verify(Consumer<Fixture> mutate) throws IOException {
        Fixture f = ok();
        mutate.accept(f);
        write(f);
        return ReportVerifier.verify(runDir, cfg);
    }

    @BeforeEach
    void setUp() throws IOException {
        Files.createDirectories(root.resolve("config"));
        Files.copy(REPO.resolve("config/ci-public.yaml"), root.resolve("config/ci-public.yaml"));
        cfg = ConfigLoader.load(root.resolve("config/ci-public.yaml"), Map.of(), root);
        runDir = root.resolve("build/chaos/" + RUN);
    }

    static Cell with(Cell c, Verdict v, String ev) {
        return new Cell(c.runId(), c.injector(), c.wiring(), c.domain(), c.service(), c.scenario(), c.label(), v,
                c.minMet(), c.idealMet(), ev, c.imageId(), c.sourceRev(), c.harnessSha(), c.timestamp());
    }

    static void replace(Fixture f, String injector, String wiring, ScenarioId s, java.util.function.UnaryOperator<Cell> op) {
        f.cells.replaceAll(c -> c.injector().equals(injector) && c.wiring().display().equals(wiring) && c.scenario() == s
                ? op.apply(c) : c);
    }

    static Stream<Arguments> violations() {
        return Stream.of(
                Arguments.of("skip 누락", (Consumer<Fixture>) f -> f.meta = new RunMeta(RUN, "c", "s", List.of()), "skipped"),
                Arguments.of("계획 셀 누락", (Consumer<Fixture>) f -> f.cells.removeIf(c -> c.scenario() == ScenarioId.S4), "계획된 셀"),
                Arguments.of("지원인데 N/S", (Consumer<Fixture>) f -> replace(f, "toxiproxy", "proxied", ScenarioId.S1b,
                        c -> with(c, Verdict.NS, "N/S: x")), "N/S"),
                Arguments.of("미지원인데 판정", (Consumer<Fixture>) f -> replace(f, "docker-pause", "proxied", ScenarioId.S1,
                        c -> with(c, Verdict.RED, "무한 hang")), "미지원"),
                Arguments.of("근거 형식", (Consumer<Fixture>) f -> replace(f, "toxiproxy", "proxied", ScenarioId.S2,
                        c -> with(c, Verdict.PASS, "ok")), "근거 형식"),
                Arguments.of("direct 셀 누락", (Consumer<Fixture>) f -> f.cells.removeIf(c -> c.wiring().display().equals("direct")
                        && c.injector().equals("docker-pause")), "direct"),
                Arguments.of("원복 확인 누락", (Consumer<Fixture>) f -> f.journal.removeIf(e -> e.scenarioId().equals("S3")), "verifyClean"),
                Arguments.of("toxiproxy UNVERIFIED", (Consumer<Fixture>) f -> f.journal.replaceAll(e -> e.scenarioId().equals("S2")
                        ? new Journal.JournalEntry(e.runId(), e.harnessSha(), e.injector(), e.target(), e.scenarioId(), e.kind(),
                        e.injectMs(), e.recoverMs(), e.verifyActive(), Verification.UNVERIFIED, e.error(), e.source()) : e), "verifyClean"),
                Arguments.of("출처 누락", (Consumer<Fixture>) f -> f.cells.replaceAll(c -> c.scenario() == ScenarioId.I1
                        ? new Cell(c.runId(), c.injector(), c.wiring(), c.domain(), c.service(), c.scenario(), c.label(),
                        c.verdict(), c.minMet(), c.idealMet(), c.evidence(), "", c.sourceRev(), c.harnessSha(), c.timestamp()) : c), "출처"),
                Arguments.of("저널 요약 누락", (Consumer<Fixture>) f -> f.summaries = false, "injector-journal"));
    }

    @Test
    @DisplayName("REQ-059: 정상 산출물은 위반 0건")
    void okFixturePasses() throws IOException {
        assertThat(verify(f -> { })).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("violations")
    @DisplayName("REQ-059: 항목별 위반을 검출한다")
    void detectsEachViolation(String name, Consumer<Fixture> mutate, String expected) throws IOException {
        assertThat(verify(mutate)).anyMatch(v -> v.contains(expected));
    }

    @Test
    @DisplayName("REQ-059: 산출물이 없으면 통과로 보지 않는다")
    void failsWhenNoArtifacts() {
        assertThat(ReportVerifier.verify(runDir, cfg)).singleElement().asString().contains("산출물 없음");
    }

    @Test
    @DisplayName("REQ-023: K1/K2 생략 사유가 meta.skipped 에 없으면 위반")
    void kafkaChainSkipRecorded() throws IOException {
        assertThat(verify(f -> f.meta = new RunMeta(RUN, "c", "s", List.of("KAFKA 대상 0건", "REDIS 대상 0건"))))
                .anyMatch(v -> v.contains("kafkaChain"));
    }

    @Test
    @DisplayName("REQ-060: 0건 도메인 사유가 meta.skipped 에 없으면 위반")
    void emptyDomainsSkippedRecorded() throws IOException {
        assertThat(verify(f -> f.meta = new RunMeta(RUN, "c", "s", List.of("kafkaChain 대상 없음으로 K1/K2 생략"))))
                .anyMatch(v -> v.contains("KAFKA 대상 0건")).anyMatch(v -> v.contains("REDIS 대상 0건"));
    }

    @Test
    @DisplayName("REQ-027: S1(거부)과 S1b(블랙홀)가 주입기 지원에 맞게 분리 기록된다")
    void s1AndS1bDistinct() throws IOException {
        assertThat(verify(f -> replace(f, "docker-pause", "proxied", ScenarioId.S1b, c -> with(c, Verdict.NS, "N/S"))))
                .anyMatch(v -> v.contains("S1b"));
    }

    @Test
    @DisplayName("REQ-028: 판정 근거는 HttpProbe 근거 형식(응답형/무응답형)이다 — 접미 표식은 허용")
    void evidenceFormatMatches() throws IOException {
        assertThat(verify(f -> replace(f, "toxiproxy", "proxied", ScenarioId.S1b,
                c -> with(c, Verdict.RED, "status=503 (10ms, 17B), baseline=200 (주입 미검증)")))).isEmpty();
        assertThat(verify(f -> replace(f, "toxiproxy", "proxied", ScenarioId.S1b, c -> with(c, Verdict.RED, "??"))))
                .anyMatch(v -> v.contains("근거 형식"));
    }

    @Test
    @DisplayName("REQ-030: direct 배선 runs 가 있으면 direct 셀이 있어야 한다")
    void directCellExists() throws IOException {
        assertThat(verify(f -> f.cells.removeIf(c -> c.wiring().display().equals("direct") && c.injector().equals("docker-pause"))))
                .anyMatch(v -> v.contains("direct"));
    }

    @Test
    @DisplayName("REQ-036: 주입이 일어난 판정 셀마다 저널에 verifyClean=INACTIVE 가 있다")
    void verifyCleanRecordedPerScenario() throws IOException {
        assertThat(verify(f -> f.journal.clear())).anyMatch(v -> v.contains("verifyClean"));
    }

    @Test
    @DisplayName("REQ-038: 모든 셀에 출처 필드가 있다")
    void cellsHaveProvenance() throws IOException {
        assertThat(verify(f -> f.cells.replaceAll(c -> new Cell(c.runId(), c.injector(), c.wiring(), c.domain(),
                c.service(), c.scenario(), c.label(), c.verdict(), c.minMet(), c.idealMet(), c.evidence(),
                c.imageId(), null, c.harnessSha(), c.timestamp())))).anyMatch(v -> v.contains("출처"));
    }

    @Test
    @DisplayName("REQ-042: 쓰인 설정 주입기마다 저널 요약이 있어야 한다")
    void journalSummaryGenerated() throws IOException {
        assertThat(verify(f -> f.summaries = false)).anyMatch(v -> v.contains("injector-journal/toxiproxy.md"));
    }

    @Test
    @DisplayName("최신 실행 디렉터리는 잡파일과 셀 없는 디렉터리를 건너뛴다")
    void latestDirIgnoresStrayFiles() throws IOException {
        write(ok());
        Path chaos = root.resolve("build/chaos");
        Files.writeString(chaos.resolve("run-ids.txt"), "x");
        Files.createDirectories(chaos.resolve("20991231-235959-ffff"));
        assertThat(RunMetaIo.latestReportDir(chaos)).contains(runDir);
    }

    @Test
    @DisplayName("REQ-076/077: S0·S7 셀도 HTTP 증거 형식 검사를 받는다")
    void httpEvidenceIncludesS0S7() {
        assertThat(ReportVerifier.HTTP_EVIDENCE).contains(ScenarioId.S0, ScenarioId.S7);
    }

    // ------------------------------------------------------------ 2단계(REQ-075·081)

    @Test
    @DisplayName("REQ-075: gapReport: false 면 저널 요약 부재는 위반이 아니다")
    void journalSummaryNotRequiredWhenGapReportOff() throws IOException {
        Files.writeString(root.resolve("config/ci-public.yaml"), "report: { gapReport: false }\n"
                + Files.readString(REPO.resolve("config/ci-public.yaml")));
        cfg = ConfigLoader.load(root.resolve("config/ci-public.yaml"), Map.of(), root);
        assertThat(verify(f -> f.summaries = false)).noneMatch(x -> x.contains("저널 요약"));
    }

    @Test
    @DisplayName("REQ-059: 이번 실행 셀이 셀 저장소에 같은 runId·verdict 로 병합돼 있지 않으면 위반")
    void storeCrossChecked() throws IOException {
        Fixture f = ok();
        write(f);
        assertThat(ReportVerifier.verify(runDir, cfg)).isEmpty();
        Path store = root.resolve(cfg.report().cellStore());
        CellStore cs = CellStore.load(store);
        Cell first = f.cells.get(0);
        cs.merge(List.of(new Cell("20261101-000000-0000", first.injector(), first.wiring(), first.domain(),
                first.service(), first.scenario(), first.label(), first.verdict(), first.minMet(), first.idealMet(),
                first.evidence(), first.imageId(), first.sourceRev(), first.harnessSha(), first.timestamp())));
        cs.save(store);
        assertThat(ReportVerifier.verify(runDir, cfg)).anyMatch(x -> x.contains("셀 저장소") && x.contains(first.key()));
        Files.delete(store);
        assertThat(ReportVerifier.verify(runDir, cfg)).anyMatch(x -> x.contains("셀 저장소"));
    }

    @Test
    @DisplayName("REQ-081: 저널 행은 셀 키 전체(도메인·배선)로 매칭되고, 행 수가 판정 시도보다 적거나 ACTIVE 면 위반")
    void journalMatchesFullCellKeyAndAttempts() {
        Cell db = new Cell(RUN, "netem", com.chaos.config.Wiring.DIRECT, com.chaos.config.Domain.DB, "auth-user",
                ScenarioId.S1, "S1 down", Verdict.RED, false, false, "무한 hang", "i", "r", "s", "t");
        Cell redis = new Cell(RUN, "netem", com.chaos.config.Wiring.DIRECT, com.chaos.config.Domain.REDIS, "auth-user",
                ScenarioId.S1, "S1 down", Verdict.RED, false, false, "무한 hang", "i", "r", "s", "t");
        var rowDb = new Journal.JournalEntry(RUN, "s", "netem", "auth-user", "S1", com.chaos.injector.FaultKind.DOWN_REFUSE,
                1, 1, Verification.ACTIVE, Verification.INACTIVE, null, "report", "DB", "direct", 1, "independent", null);
        assertThat(ReportVerifier.rowsFor(db, List.of(rowDb))).hasSize(1);
        assertThat(ReportVerifier.rowsFor(redis, List.of(rowDb))).isEmpty();
        Cell proxied = new Cell(RUN, "netem", com.chaos.config.Wiring.PROXIED, com.chaos.config.Domain.DB, "auth-user",
                ScenarioId.S1, "S1 down", Verdict.RED, false, false, "무한 hang", "i", "r", "s", "t");
        assertThat(ReportVerifier.rowsFor(proxied, List.of(rowDb))).as("배선이 다르면 매칭하지 않는다").isEmpty();
        // 1단계 행(도메인·배선 없음)은 호환을 위해 매칭된다
        var legacy = new Journal.JournalEntry(RUN, "s", "netem", "auth-user", "S1", com.chaos.injector.FaultKind.DOWN_REFUSE,
                1, 1, Verification.ACTIVE, Verification.INACTIVE, null, "report");
        assertThat(ReportVerifier.rowsFor(redis, List.of(legacy))).hasSize(1);

        Attempt a = Attempt.http(Verdict.RED, false, false, "TIMEOUT", 15000, false, "무한 hang");
        Cell rep = new Cell(RUN, "netem", com.chaos.config.Wiring.DIRECT, com.chaos.config.Domain.DB, "auth-user",
                ScenarioId.S1, "S1 down", Verdict.RED, false, false, "무한 hang", "i", "r", "s", "t", List.of(a, a), false);
        assertThat(ReportVerifier.journalViolations(rep, List.of(rowDb), null)).anyMatch(x -> x.contains("저널 행 부족"));
        var active = new Journal.JournalEntry(RUN, "s", "netem", "auth-user", "S1", com.chaos.injector.FaultKind.DOWN_REFUSE,
                1, 1, Verification.ACTIVE, Verification.ACTIVE, null, "report", "DB", "direct", 2, "independent", null);
        assertThat(ReportVerifier.journalViolations(rep, List.of(rowDb, active), null)).anyMatch(x -> x.contains("verifyClean"));
        assertThat(ReportVerifier.journalViolations(rep, List.of(rowDb, rowDb), null)).isEmpty();
    }

    @Test
    @DisplayName("REQ-081: KafkaChain K2 행(도메인 KAFKA)도 셀과 매칭된다")
    void k2RowMatches() {
        Cell k2 = new Cell(RUN, "toxiproxy", com.chaos.config.Wiring.PROXIED, com.chaos.config.Domain.KAFKA, "analytics",
                ScenarioId.K2, "K2", Verdict.PASS, true, true, "ok", "i", "r", "s", "t");
        var row = new Journal.JournalEntry(RUN, "s", "toxiproxy", "analytics", "K2", com.chaos.injector.FaultKind.DOWN_REFUSE,
                1, 1, Verification.ACTIVE, Verification.INACTIVE, null, "report", "KAFKA", "proxied", 1, "independent", null);
        assertThat(ReportVerifier.rowsFor(k2, List.of(row))).hasSize(1);
    }

    @Test
    @DisplayName("REQ-075: 비교 검사는 이번 runId 의 계획 셀만 보고 INVALID·attempts 부족·사본 없음을 위반으로 본다")
    void compareChecksScopedToRun() throws IOException {
        Files.writeString(root.resolve("config/ci-public.yaml"),
                "report: { cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: true }\n"
                        + Files.readString(REPO.resolve("config/ci-public.yaml")));
        cfg = ConfigLoader.load(root.resolve("config/ci-public.yaml"), Map.of(), root);
        Attempt one = Attempt.http(Verdict.RED, false, false, "TIMEOUT", 15000, false, "무한 hang");
        java.util.function.Consumer<Fixture> compare = f -> {
            f.cells.replaceAll(c -> c.verdict() == Verdict.NS || !(c.scenario().viaSpi() || c.scenario() == ScenarioId.S0) ? c
                    : new Cell(c.runId(), c.injector(), c.wiring(), c.domain(), c.service(), c.scenario(), c.label(),
                    c.verdict(), c.minMet(), c.idealMet(), c.evidence(), c.imageId(), c.sourceRev(), c.harnessSha(),
                    c.timestamp(), List.of(one), false));
        };
        java.util.function.Function<Fixture, List<String>> run = f -> {
            try {
                write(f);
                List<Cell> store = new ArrayList<>(f.cells);
                // 다른 실행의 INVALID 셀(계획 밖 대상)은 이번 검사 대상이 아니다
                store.add(new Cell("20261101-000000-0000", "netem", com.chaos.config.Wiring.DIRECT,
                        com.chaos.config.Domain.DB, "auth-user", ScenarioId.S1, "S1", Verdict.INVALID, false, false,
                        "INVALID(x)", "i", "r", "s", "t"));
                CellStore cs = CellStore.load(root.resolve("docs/reports/compare-cells.json"));
                cs.merge(store);
                cs.save(root.resolve("docs/reports/compare-cells.json"));
                return ReportVerifier.verify(runDir, cfg);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };
        Fixture ok = ok();
        compare.accept(ok);
        Files.createDirectories(root.resolve("docs/reports/compare-journals"));
        Files.writeString(root.resolve("docs/reports/compare-journals/" + RUN + ".jsonl"), "");
        assertThat(run.apply(ok)).isEmpty();

        Fixture invalid = ok();
        compare.accept(invalid);
        replace(invalid, "toxiproxy", "proxied", ScenarioId.S3, c -> with(c, Verdict.INVALID, "INVALID(주입 실패: x)"));
        assertThat(run.apply(invalid)).anyMatch(x -> x.contains("INVALID"));

        Fixture noAttempts = ok();
        assertThat(run.apply(noAttempts)).anyMatch(x -> x.contains("attempts"));

        // ① 부정 경로: 저장소에 계획 키는 있지만 이전 실행(runId 다름)의 셀이다
        Fixture stale = ok();
        compare.accept(stale);
        write(stale);
        Path store = root.resolve("docs/reports/compare-cells.json");
        Files.deleteIfExists(store);
        CellStore old = CellStore.load(store);
        old.merge(stale.cells.stream().map(c -> new Cell("20261101-000000-0000", c.injector(), c.wiring(), c.domain(),
                c.service(), c.scenario(), c.label(), c.verdict(), c.minMet(), c.idealMet(), c.evidence(), c.imageId(),
                c.sourceRev(), c.harnessSha(), c.timestamp(), c.attempts(), c.flaky())).toList());
        old.save(store);
        assertThat(ReportVerifier.verify(runDir, cfg)).anyMatch(x -> x.contains("비교 저장소에 이번 실행 셀 없음"));

        Files.delete(root.resolve("docs/reports/compare-journals/" + RUN + ".jsonl"));
        Fixture noCopy = ok();
        compare.accept(noCopy);
        assertThat(run.apply(noCopy)).anyMatch(x -> x.contains("저널 사본"));
    }

    @Test
    @DisplayName("REQ-075/097: CTK 결과는 이번 runId·실험 3개·잔존 clean 이어야 한다")
    void ctkResultChecks() throws IOException {
        Path f = root.resolve("docs/reports/ctk-results.json");
        Files.createDirectories(f.getParent());
        CtkResults ok = new CtkResults(RUN, List.of(
                new CtkResults.Experiment("s2-cm4sb-latency", "completed", 1, true, "clean"),
                new CtkResults.Experiment("s7-cm4sb-error", "deviated", 1, true, "clean"),
                new CtkResults.Experiment("s1-toxiproxy-down", "deviated", 1, true, "clean")), null);
        CellStore.MAPPER.writeValue(f.toFile(), ok);
        assertThat(ReportVerifier.ctkViolations(root, RUN)).isEmpty();
        assertThat(ReportVerifier.ctkViolations(root, "other")).anyMatch(x -> x.contains("runId"));
        CellStore.MAPPER.writeValue(f.toFile(), new CtkResults(RUN, List.of(ok.experiments().get(0),
                new CtkResults.Experiment("s7-cm4sb-error", "deviated", 1, true, "active")), null));
        assertThat(ReportVerifier.ctkViolations(root, RUN)).anyMatch(x -> x.contains("3개"))
                .anyMatch(x -> x.contains("잔존"));
    }

    // ------------------------------------------------------------ 3단계(REQ-114·122·124·152)

    static com.chaos.injector.FaultInjector cpuOnly() {
        Map<com.chaos.injector.FaultKind, java.util.Optional<com.chaos.config.FaultCommandConfig>> faults =
                new java.util.EnumMap<>(com.chaos.injector.FaultKind.class);
        for (com.chaos.injector.FaultKind k : com.chaos.injector.FaultKind.values()) {
            faults.put(k, java.util.Optional.empty());
        }
        faults.put(com.chaos.injector.FaultKind.CPU_SATURATE, java.util.Optional.of(
                new com.chaos.config.FaultCommandConfig(List.of("true"), List.of("true"), null, null, 5)));
        return new com.chaos.injector.CommandInjector("res", new com.chaos.config.CommandInjectorConfig(faults),
                Path.of("build/tmp/res"));
    }

    static Cell svc(ScenarioId s, Verdict v, String evidence) {
        return new Cell(RUN, "res", com.chaos.config.Wiring.NA, com.chaos.config.Domain.SERVICE, "petclinic", s,
                s.label(), v, v == Verdict.PASS, false, evidence, "i", "r", "s", "t");
    }

    @Test
    @DisplayName("REQ-152: 지원 집합은 셀의 도메인 대상으로 계산한다 — CPU_SATURATE 만 지원하는 주입기의 SERVICE 셀 PASS·DB 셀 N/S 는 위반 0")
    void supportedPerDomain() {
        com.chaos.injector.FaultInjector inj = cpuOnly();
        Cell r1 = svc(ScenarioId.R1, Verdict.PASS, "status=200 (100ms, 17B), 부하 CPU 98%");
        Cell s1 = new Cell(RUN, "res", com.chaos.config.Wiring.DIRECT, com.chaos.config.Domain.DB, "petclinic",
                ScenarioId.S1, "S1 down", Verdict.NS, false, false, "N/S: res 은(는) DOWN_REFUSE 미지원", "i", "r", "s", "t");
        assertThat(ReportVerifier.supportViolations(r1, inj)).isEmpty();
        assertThat(ReportVerifier.supportViolations(s1, inj)).isEmpty();
        Cell r2ns = svc(ScenarioId.R2, Verdict.PASS, "status=200 (100ms, 17B)");
        assertThat(ReportVerifier.supportViolations(r2ns, inj)).anyMatch(x -> x.contains("미지원 장애인데 N/S 가 아님"));
        Cell r1ns = svc(ScenarioId.R1, Verdict.NS, "N/S");
        assertThat(ReportVerifier.supportViolations(r1ns, inj)).anyMatch(x -> x.contains("지원하는 장애인데 N/S"));
    }

    @Test
    @DisplayName("REQ-114: SERVICE 셀은 journal wiring n/a·domain SERVICE 행과 매칭된다")
    void serviceJournalMatches() {
        Cell r1 = svc(ScenarioId.R1, Verdict.PASS, "status=200 (100ms, 17B)");
        var row = new Journal.JournalEntry(RUN, "s", "res", "petclinic", "R1", com.chaos.injector.FaultKind.CPU_SATURATE,
                1, 1, Verification.ACTIVE, Verification.INACTIVE, null, "report", "SERVICE", "n/a", 1, "independent", null);
        assertThat(ReportVerifier.rowsFor(r1, List.of(row))).hasSize(1);
        var dbRow = new Journal.JournalEntry(RUN, "s", "res", "petclinic", "R1", com.chaos.injector.FaultKind.CPU_SATURATE,
                1, 1, Verification.ACTIVE, Verification.INACTIVE, null, "report", "DB", "direct", 1, "independent", null);
        assertThat(ReportVerifier.rowsFor(r1, List.of(dbRow))).isEmpty();
    }

    @Test
    @DisplayName("REQ-122: 사망 행(died=true)도 verifyClean INACTIVE·행 수 검사를 그대로 받는다")
    void diedRowCleanRequired() {
        Attempt red = new Attempt(Verdict.RED, false, false, "-", null, null, null, null, null, false, "컨테이너 사망(inject)");
        Cell r2 = new Cell(RUN, "res", com.chaos.config.Wiring.NA, com.chaos.config.Domain.SERVICE, "petclinic",
                ScenarioId.R2, "R2 mem-pressure", Verdict.RED, false, false, "컨테이너 사망(inject)", "i", "r", "s", "t",
                List.of(red), false);
        java.util.function.BiFunction<Verification, Integer, Journal.JournalEntry> row = (vc, n) -> new Journal.JournalEntry(
                RUN, "s", "res", "petclinic", "R2", com.chaos.injector.FaultKind.MEM_PRESSURE, 1, 1,
                Verification.UNVERIFIED, vc, null, "report", "SERVICE", "n/a", n, "independent", null, true);
        assertThat(ReportVerifier.journalViolations(r2, List.of(row.apply(Verification.INACTIVE, 1)), null)).isEmpty();
        assertThat(ReportVerifier.journalViolations(r2, List.of(row.apply(Verification.ACTIVE, 1)), null))
                .anyMatch(x -> x.contains("verifyClean"));
        assertThat(ReportVerifier.journalViolations(r2, List.of(), null)).anyMatch(x -> x.contains("저널"));
    }

    @Test
    @DisplayName("REQ-124: S8·R1·R2 판정 셀의 증거는 HTTP 형식 또는 컨테이너 사망(<단계>) 형식이어야 한다(빈 문자열은 위반)")
    void resourceEvidenceChecked() {
        assertThat(ReportVerifier.HTTP_EVIDENCE).contains(ScenarioId.S8, ScenarioId.R1, ScenarioId.R2);
        assertThat(ReportVerifier.evidenceViolation(svc(ScenarioId.R1, Verdict.PASS, ""))).isPresent();
        assertThat(ReportVerifier.evidenceViolation(svc(ScenarioId.R1, Verdict.RED, "컨테이너 사망(probe)"))).isEmpty();
        assertThat(ReportVerifier.evidenceViolation(svc(ScenarioId.R2, Verdict.RED, "컨테이너 사망(final)"))).isEmpty();
        assertThat(ReportVerifier.evidenceViolation(svc(ScenarioId.R2, Verdict.RED, "컨테이너 사망(elsewhere)"))).isPresent();
        assertThat(ReportVerifier.evidenceViolation(svc(ScenarioId.R1, Verdict.PASS,
                "status=200 (100ms, 17B), 부하 CPU 98%"))).isEmpty();
        assertThat(ReportVerifier.evidenceViolation(svc(ScenarioId.R2, Verdict.PASS,
                "status=200 (100ms, 17B), 메모리 701/1024MB"))).isEmpty();
        Cell s8 = new Cell(RUN, "toxiproxy", com.chaos.config.Wiring.PROXIED, com.chaos.config.Domain.DB, "petclinic",
                ScenarioId.S8, "S8 latency+300ms", Verdict.PASS, true, true, "", "i", "r", "s", "t");
        assertThat(ReportVerifier.evidenceViolation(s8)).isPresent();
        assertThat(ReportVerifier.evidenceViolation(svc(ScenarioId.R1, Verdict.INVALID, "INVALID(부하 소실: x)"))).isEmpty();
    }
}
