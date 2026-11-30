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
}
