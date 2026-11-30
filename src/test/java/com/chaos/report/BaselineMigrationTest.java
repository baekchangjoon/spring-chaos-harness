package com.chaos.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.Wiring;
import com.chaos.plan.ScenarioId;
import com.chaos.support.Unit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class BaselineMigrationTest {

    static final Path ROOT = Path.of(System.getProperty("user.dir")).toAbsolutePath();

    @Test
    @DisplayName("REQ-040: 기준선 74셀(red 12, N/A 3)이 고정 출처값으로 손실 없이 이관된다")
    void migrates74CellsWith12Red() throws Exception {
        List<Cell> cells = BaselineMigrator.migrate(ROOT.resolve("docs/reports/2026-08-10-baseline.md"));
        assertThat(cells).hasSize(74);
        assertThat(cells).filteredOn(c -> c.verdict() == Verdict.RED).hasSize(12);
        assertThat(cells).filteredOn(c -> c.verdict() == Verdict.NA)
                .extracting(Cell::service).containsExactlyInAnyOrder("auth-user", "diary", "mindgraph");
        assertThat(cells).allSatisfy(c -> {
            assertThat(c.runId()).isEqualTo("baseline-2026-08-10");
            assertThat(c.harnessSha()).isEqualTo("f2e996b");
            assertThat(c.imageId()).isEqualTo("unknown");
            assertThat(c.sourceRev()).isEqualTo("unknown");
            assertThat(c.timestamp()).isEqualTo("2026-08-10T00:00:00Z");
            if (c.scenario() == ScenarioId.S6) {
                assertThat(c.injector()).isEqualTo("jdbc-side");
                assertThat(c.wiring()).isEqualTo(Wiring.DIRECT);
            } else if (c.scenario().id().startsWith("I")) {
                assertThat(c.injector()).isEqualTo("docker-api");
                assertThat(c.wiring()).isEqualTo(Wiring.NA);
            } else {
                assertThat(c.injector()).isEqualTo("toxiproxy");
                assertThat(c.wiring()).isEqualTo(Wiring.PROXIED);
            }
        });
        assertThat(cells).filteredOn(c -> c.scenario() == ScenarioId.I3).first()
                .extracting(Cell::label).isEqualTo("I3 cpu-throttle 5%");
        var expectedKeys = new HashSet<>(Files.readAllLines(
                ROOT.resolve("src/test/resources/report-fixtures/baseline-keys.txt")));
        assertThat(cells.stream().map(Cell::key).collect(Collectors.toSet())).isEqualTo(expectedKeys);
    }
}
