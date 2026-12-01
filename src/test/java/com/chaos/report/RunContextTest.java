package com.chaos.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.ConfigLoader;
import com.chaos.config.Domain;
import com.chaos.config.HarnessConfig;
import com.chaos.config.Wiring;
import com.chaos.plan.ScenarioId;
import com.chaos.support.Unit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Unit
class RunContextTest {

    static final Path REPO = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @TempDir
    Path root;

    HarnessConfig cfg(String reportLine) throws Exception {
        Files.createDirectories(root.resolve("config"));
        String yaml = Files.readString(REPO.resolve("config/ci-public.yaml"));
        Path f = root.resolve("config/c.yaml");
        Files.writeString(f, reportLine + yaml);
        return ConfigLoader.load(f, Map.of(), root);
    }

    static Cell cell(String run) {
        return new Cell(run, "toxiproxy", Wiring.PROXIED, Domain.DB, "petclinic", ScenarioId.S1, "S1 down", Verdict.PASS,
                true, false, "status=500 (1ms, 1B), baseline=200", "img", "rev", "sha", "t");
    }

    @Test
    @DisplayName("REQ-075: 비교 설정이면 셀은 비교 저장소에만 병합되고 저널이 사본으로 복사되며 meta 에 cellStore 가 남는다")
    void reportConfigSelectsStoreAndCopiesJournal() throws Exception {
        HarnessConfig cfg = cfg("report: { cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: true }\n");
        Path buildChaos = root.resolve("build/chaos");
        RunContext ctx = RunContext.of("20261130-010101-aaaa", "sha", Journal.NOOP, buildChaos);
        Files.createDirectories(ctx.dir());
        Files.writeString(ctx.dir().resolve("journal.jsonl"), "{\"source\":\"report\"}\n");
        ctx.add(cell(ctx.runId()));
        ctx.finish(cfg);
        assertThat(root.resolve("docs/reports/compare-cells.json")).exists();
        assertThat(root.resolve("docs/reports/gap-cells.json")).doesNotExist();
        assertThat(root.resolve("docs/reports/compare-journals/20261130-010101-aaaa.jsonl"))
                .hasContent("{\"source\":\"report\"}");
        assertThat(RunMetaIo.read(ctx.dir()).cellStore()).isEqualTo("docs/reports/compare-cells.json");
    }

    @Test
    @DisplayName("REQ-075: 비교 저장소 파일이 없는 첫 실행에도 저장소를 만든다")
    void createsCompareStoreOnFirstRun() throws Exception {
        HarnessConfig cfg = cfg("report: { cellStore: docs/reports/compare-cells.json, gapReport: false, keepJournals: false }\n");
        RunContext ctx = RunContext.of("20261130-010102-bbbb", "sha", Journal.NOOP, root.resolve("build/chaos"));
        ctx.add(cell(ctx.runId()));
        ctx.finish(cfg);
        assertThat(CellStore.load(root.resolve("docs/reports/compare-cells.json")).cells()).hasSize(1);
        assertThat(root.resolve("docs/reports/compare-journals")).doesNotExist();
    }

    @Test
    @DisplayName("REQ-065: 주입기 메타(injectors.json)에 unit·verifyMode 가 기록되고 렌더러가 그대로 읽는다")
    void injectorMetaRecordsUnitAndVerifyMode() throws Exception {
        RunContext ctx = RunContext.of("20261130-010103-cccc", "sha", Journal.NOOP, root.resolve("build/chaos"));
        ctx.recordInjectorMeta("cm4sb", new InjectorMeta(com.chaos.injector.InjectionPoint.CONTAINER_RUNTIME,
                java.util.List.of(), java.util.List.of(), java.util.List.of(), "Spring @Repository 메서드 호출", "self-reported"));
        Map<String, InjectorMeta> read = CellStore.MAPPER.readValue(ctx.dir().resolve("injectors.json").toFile(),
                new com.fasterxml.jackson.core.type.TypeReference<Map<String, InjectorMeta>>() { });
        assertThat(read.get("cm4sb").unit()).isEqualTo("Spring @Repository 메서드 호출");
        assertThat(read.get("cm4sb").verifyMode()).isEqualTo("self-reported");
    }
}
