package com.chaos.report;

import static com.chaos.report.ReportFixtures.cell;
import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.Domain;
import com.chaos.config.Wiring;
import com.chaos.plan.ScenarioId;
import com.chaos.support.Unit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@Unit
class GapReportTest {

    static final String BASE = "baseline-2026-08-10";
    static final RunMeta META = new RunMeta("20261130-120000-abcd", "chaos-harness.yaml", "abc1234", List.of());

    @TempDir
    Path dir;

    private static String render(CellStore store, Set<String> targets) {
        return ReportRenderer.render(store, targets, Map.of(), Set.of(), META, Optional.empty());
    }

    @Test
    @DisplayName("REQ-037: verdict 를 명시 저장하고 합계를 verdict 별로 센다")
    void verdictStoredAndTotalsPerVerdict() {
        CellStore store = new CellStore();
        store.merge(List.of(
                cell("petclinic", ScenarioId.S1, Verdict.PASS, "r"),
                cell("petclinic", ScenarioId.S2, Verdict.RED, "r"),
                cell("petclinic", ScenarioId.S3, Verdict.NS, "r"),
                cell("petclinic", ScenarioId.S6, Verdict.NA, "r"),
                cell("petclinic", ScenarioId.S5, Verdict.INVALID, "r")));
        String md = render(store, Set.of("petclinic"));
        assertThat(md).contains("합계: pass 1 / red 1 / N/S 1 / N/A 1 / INVALID 1");
        assertThat(md).contains("| S2 latency+3s | red |").contains("| S3 reset | N/S |")
                .contains("| S6 table-lock | N/A |").contains("| S5 recover | INVALID |");
    }

    @Test
    @DisplayName("REQ-039: 저장→로드→저장 왕복이 바이트 단위로 같고, 새 셀이 이기며, 설정 외 대상은 숨긴 셀로 센다")
    void roundTripAndHiddenCount() throws IOException {
        Path f = dir.resolve("gap-cells.json");
        CellStore a = new CellStore();
        a.merge(List.of(cell("petclinic", ScenarioId.S1, Verdict.RED, "r1"),
                cell("diary", ScenarioId.S1, Verdict.PASS, "r1"),
                cell("diary", ScenarioId.S2, Verdict.PASS, "r1")));
        a.save(f);
        byte[] first = Files.readAllBytes(f);
        CellStore.load(f).save(f);
        assertThat(Files.readAllBytes(f)).isEqualTo(first);

        CellStore b = CellStore.load(f);
        b.merge(List.of(cell("petclinic", ScenarioId.S1, Verdict.PASS, "r2")));
        assertThat(b.cells()).filteredOn(c -> c.service().equals("petclinic")).singleElement()
                .extracting(Cell::runId).isEqualTo("r2");
        assertThat(render(b, Set.of("petclinic"))).contains("숨긴 셀 2개(설정 외 대상)");
    }

    @Test
    @DisplayName("REQ-063: 이관 셀과 새 셀이 같은 (injector, wiring, domain, service, scenarioId)면 하나로 합쳐진다")
    void keyUsesScenarioId() {
        CellStore s = new CellStore();
        s.merge(List.of(cell("petclinic", ScenarioId.S1, Verdict.RED, BASE)));
        s.merge(List.of(cell("petclinic", ScenarioId.S1, Verdict.RED, "r")));
        assertThat(s.cells()).hasSize(1);
    }

    @Test
    @DisplayName("근거의 | 와 개행은 표를 깨지 않게 바뀐다")
    void evidenceEscaped() {
        CellStore s = new CellStore();
        s.merge(List.of(cell("toxiproxy", Wiring.PROXIED, Domain.DB, "petclinic", ScenarioId.S1, Verdict.RED, "r",
                "a|b\nc")));
        assertThat(render(s, Set.of("petclinic"))).contains("| a/b c |");
    }

    static Stream<Arguments> transitions() {
        return Stream.of(
                Arguments.of(Verdict.PASS, Verdict.PASS, true, Change.KEPT_PASS),
                Arguments.of(Verdict.PASS, Verdict.RED, true, Change.NEW_RED),
                Arguments.of(Verdict.PASS, Verdict.NS, true, Change.UNJUDGEABLE_NS),
                Arguments.of(Verdict.PASS, Verdict.NA, true, Change.UNJUDGEABLE_NA),
                Arguments.of(Verdict.PASS, Verdict.INVALID, true, Change.UNJUDGEABLE_INVALID),
                Arguments.of(Verdict.PASS, null, true, Change.NOT_RUN),
                Arguments.of(Verdict.PASS, null, false, Change.GONE),
                Arguments.of(Verdict.RED, Verdict.PASS, true, Change.RESOLVED),
                Arguments.of(Verdict.RED, Verdict.RED, true, Change.KEPT_RED),
                Arguments.of(Verdict.RED, Verdict.NS, true, Change.UNJUDGEABLE_NS),
                Arguments.of(Verdict.RED, Verdict.NA, true, Change.UNJUDGEABLE_NA),
                Arguments.of(Verdict.RED, Verdict.INVALID, true, Change.UNJUDGEABLE_INVALID),
                Arguments.of(Verdict.RED, null, true, Change.NOT_RUN),
                Arguments.of(Verdict.RED, null, false, Change.GONE),
                Arguments.of(Verdict.NA, Verdict.PASS, true, Change.CHANGED),
                Arguments.of(Verdict.NA, Verdict.RED, true, Change.CHANGED),
                Arguments.of(Verdict.NA, Verdict.NS, true, Change.CHANGED),
                Arguments.of(Verdict.NA, Verdict.NA, true, Change.KEPT_NA),
                Arguments.of(Verdict.NA, Verdict.INVALID, true, Change.UNJUDGEABLE_INVALID),
                Arguments.of(Verdict.NA, null, true, Change.NOT_RUN),
                Arguments.of(Verdict.NA, null, false, Change.GONE),
                Arguments.of(null, Verdict.PASS, true, Change.NEW),
                Arguments.of(null, Verdict.RED, true, Change.NEW),
                Arguments.of(null, Verdict.NS, true, Change.NEW),
                Arguments.of(null, Verdict.NA, true, Change.NEW),
                Arguments.of(null, Verdict.INVALID, true, Change.NEW));
    }

    @ParameterizedTest(name = "{0} → {1} (planned={2}) = {3}")
    @MethodSource("transitions")
    @DisplayName("REQ-041: 기준선 대비 변화가 전이 표대로 분류된다")
    void changeClassification(Verdict base, Verdict cur, boolean planned, Change expected) {
        Cell b = base == null ? null : cell("petclinic", ScenarioId.S1, base, BASE);
        Cell c = cur == null ? null : cell("petclinic", ScenarioId.S1, cur, "r");
        String key = (b != null ? b : c).key();
        Map<String, Cell> bm = b == null ? Map.of() : Map.of(key, b);
        Map<String, Cell> cm = c == null ? Map.of() : Map.of(key, c);
        assertThat(ChangeClassifier.classify(bm, cm, planned ? Set.of(key) : Set.of()))
                .containsEntry(key, expected);
    }

    @Test
    @DisplayName("REQ-041: 변화 절은 렌더링마다 생성되고 숨긴 대상은 빠지며 저장소에 섞이지 않는다")
    void changeSectionExcludesHiddenTargets() {
        Cell bp = cell("petclinic", ScenarioId.S1, Verdict.RED, BASE);
        Cell bd = cell("diary", ScenarioId.S1, Verdict.RED, BASE);
        CellStore store = new CellStore();
        store.merge(List.of(bp, bd, cell("petclinic", ScenarioId.S1, Verdict.RED, "r")));
        Map<String, Cell> baseline = Stream.of(bp, bd).collect(Collectors.toMap(Cell::key, Function.identity()));
        String md = ReportRenderer.render(store, Set.of("petclinic"), baseline, Set.of(bp.key()), META, Optional.empty());
        String change = md.substring(md.indexOf("## 기준선 대비 변화"));
        assertThat(change).contains("유지(red)").doesNotContain("| diary |");
        assertThat(store.cells()).hasSize(2);
    }

    @Test
    @DisplayName("사람이 쓴 메모가 있으면 리포트 끝 '## 메모' 절로 붙는다")
    void notesAppended() {
        String md = ReportRenderer.render(new CellStore(), Set.of(), Map.of(), Set.of(), META, Optional.of("원인 조사"));
        assertThat(md).endsWith("## 메모\n\n원인 조사\n");
    }

    @Test
    @DisplayName("변화 절의 기준선 표기는 기준선 셀의 runId·harnessSha 에서 가져온다")
    void baselineLabelFromCells() {
        Cell b = new Cell("baseline-2027-01-01", "toxiproxy", Wiring.PROXIED, Domain.DB, "petclinic", ScenarioId.S1,
                "S1 down", Verdict.RED, false, false, "x", "unknown", "unknown", "abc9999", "t");
        CellStore store = new CellStore();
        store.merge(List.of(b));
        String md = ReportRenderer.render(store, Set.of("petclinic"), Map.of(b.key(), b), Set.of(b.key()), META,
                Optional.empty());
        assertThat(md).contains("기준선 `baseline-2027-01-01`(abc9999) 대비");
    }
}
