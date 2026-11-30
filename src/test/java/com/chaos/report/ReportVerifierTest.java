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
}
