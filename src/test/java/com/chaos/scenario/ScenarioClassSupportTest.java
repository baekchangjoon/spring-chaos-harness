package com.chaos.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.DbConfig;
import com.chaos.config.Dependencies;
import com.chaos.config.Domain;
import com.chaos.config.TargetConfig;
import com.chaos.config.Visibility;
import com.chaos.config.Wiring;
import com.chaos.plan.RunUnit;
import com.chaos.plan.ScenarioId;
import com.chaos.report.Cell;
import com.chaos.report.Journal;
import com.chaos.report.RunContext;
import com.chaos.report.Verdict;
import com.chaos.support.DbKind;
import com.chaos.support.Unit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ScenarioClassSupportTest {

    @Test
    @DisplayName("시나리오 본문이 예외로 끝나도 기록되지 않은 계획 셀은 INVALID 로 남는다(셀이 사라지지 않는다)")
    void unrecordedScenariosBecomeInvalid() {
        TargetConfig t = new TargetConfig("diary", "img", 1, "p", "/h", "/b", "/s",
                new DbConfig(DbKind.MYSQL, "s", null), Map.of(), Dependencies.NONE, null, null, Visibility.PUBLIC);
        RunUnit u = new RunUnit(t, "docker-api", Wiring.NA, Domain.INSTANCE,
                List.of(ScenarioId.I1, ScenarioId.I2, ScenarioId.I3, ScenarioId.I4));
        RunContext ctx = RunContext.of("20261130-000000-0002", "sha", Journal.NOOP);
        Cell i1 = ScenarioRunner.cell(u, ScenarioId.I1, Verdict.PASS, true, true, "ok", "img", "rev", ctx);

        List<Cell> filled = ScenarioClassSupport.fillMissing(u, List.of(i1), "시나리오 실행 오류: boom", ctx);

        assertThat(filled).extracting(Cell::scenario)
                .containsExactly(ScenarioId.I1, ScenarioId.I2, ScenarioId.I3, ScenarioId.I4);
        assertThat(filled.get(0).verdict()).isEqualTo(Verdict.PASS);
        assertThat(filled.subList(1, 4)).allSatisfy(c -> {
            assertThat(c.verdict()).isEqualTo(Verdict.INVALID);
            assertThat(c.evidence()).isEqualTo("INVALID(시나리오 실행 오류: boom)");
        });
    }

    @Test
    @DisplayName("KafkaChain: K1 을 측정한 뒤 K2 단계에서 예외가 나도 K1 셀은 보존되고 K2 만 INVALID 다")
    void partialCellsSurviveBodyFailure() {
        TargetConfig t = new TargetConfig("analytics", "img", 1, "p", "/h", "/b", "/s",
                new DbConfig(DbKind.MYSQL, "s", null), Map.of(), Dependencies.NONE, null, null, Visibility.PUBLIC);
        RunUnit u = new RunUnit(t, "toxiproxy", Wiring.PROXIED, Domain.KAFKA, List.of(ScenarioId.K1, ScenarioId.K2));
        RunContext ctx = RunContext.of("20261130-000000-0003", "sha", Journal.NOOP);
        Cell k1 = ScenarioRunner.cell(u, ScenarioId.K1, Verdict.PASS, true, true, "발행 1건 반영", "img", "rev", ctx);

        List<Cell> cells = ScenarioClassSupport.cellsOnBodyFailure(u,
                new ScenarioClassSupport.PartialCellsException(List.of(k1), new IllegalStateException("publish boom")), ctx);

        assertThat(cells).extracting(Cell::scenario).containsExactly(ScenarioId.K1, ScenarioId.K2);
        assertThat(cells.get(0).verdict()).isEqualTo(Verdict.PASS);
        assertThat(cells.get(1).verdict()).isEqualTo(Verdict.INVALID);
        assertThat(cells.get(1).evidence()).isEqualTo("INVALID(시나리오 실행 오류: IllegalStateException)");
    }

    @Test
    @DisplayName("REQ-116: SERVICE 단위의 스택 wiring 맵은 {DB: DIRECT}(프록시가 측정에 끼어들지 않는다)")
    void serviceUnitWiresDbDirect() {
        TargetConfig t = new TargetConfig("petclinic", "img", 1, "p", "/h", "/b", "/s",
                new DbConfig(DbKind.MYSQL, "s", null), Map.of(), Dependencies.NONE, null, null, Visibility.PUBLIC);
        RunUnit svc = new RunUnit(t, "stress-ng", Wiring.NA, Domain.SERVICE, List.of(ScenarioId.R1));
        assertThat(ScenarioClassSupport.stackWiring(svc))
                .isEqualTo(Map.of(com.chaos.support.Dependency.DB, Wiring.DIRECT));
        RunUnit db = new RunUnit(t, "netem", Wiring.DIRECT, Domain.DB, List.of(ScenarioId.S1));
        assertThat(ScenarioClassSupport.stackWiring(db)).isEqualTo(Map.of(com.chaos.support.Dependency.DB, Wiring.DIRECT));
        RunUnit proxied = new RunUnit(t, "toxiproxy", Wiring.PROXIED, Domain.DB, List.of(ScenarioId.S1));
        assertThat(ScenarioClassSupport.stackWiring(proxied))
                .isEqualTo(Map.of(com.chaos.support.Dependency.DB, Wiring.PROXIED));
        RunUnit inst = new RunUnit(t, "docker-api", Wiring.NA, Domain.INSTANCE, List.of(ScenarioId.I1));
        assertThat(ScenarioClassSupport.stackWiring(inst)).isEmpty();
    }
}
