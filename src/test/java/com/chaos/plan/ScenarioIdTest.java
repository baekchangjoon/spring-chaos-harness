package com.chaos.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.Domain;
import com.chaos.injector.FaultKind;
import com.chaos.report.AttemptAggregation;
import com.chaos.support.Unit;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class ScenarioIdTest {

    @Test
    @DisplayName("REQ-117: S8 은 라벨 'S8 latency+300ms', DB·LATENCY, 기본 집합에 없고 프로브 15초·경계 13.5초다")
    void s8Definition() {
        assertThat(ScenarioId.S8.label()).isEqualTo("S8 latency+300ms");
        assertThat(ScenarioId.S8.domains()).isEqualTo(Set.of(Domain.DB));
        assertThat(ScenarioId.S8.requiredFault()).contains(FaultKind.LATENCY);
        assertThat(ScenarioId.defaults(Domain.DB)).doesNotContain(ScenarioId.S8);
        assertThat(AttemptAggregation.probeTimeoutSec(ScenarioId.S8)).isEqualTo(15);
        assertThat(AttemptAggregation.boundary(ScenarioId.S8, 13_500L, true)).isTrue();
        assertThat(AttemptAggregation.boundary(ScenarioId.S8, 13_499L, true)).isFalse();
        assertThat(ScenarioId.fromId("S8")).isEqualTo(ScenarioId.S8);
    }

    @Test
    @DisplayName("REQ-118/119: R1·R2 는 SERVICE 도메인 자원 시나리오이고 기본 집합에 없으며 프로브 15초·경계 13.5초다")
    void resourceScenarioDefinitions() {
        assertThat(ScenarioId.R1.label()).isEqualTo("R1 cpu-saturate");
        assertThat(ScenarioId.R2.label()).isEqualTo("R2 mem-pressure");
        assertThat(ScenarioId.R1.domains()).isEqualTo(Set.of(Domain.SERVICE));
        assertThat(ScenarioId.R2.domains()).isEqualTo(Set.of(Domain.SERVICE));
        assertThat(ScenarioId.R1.requiredFault()).contains(FaultKind.CPU_SATURATE);
        assertThat(ScenarioId.R2.requiredFault()).contains(FaultKind.MEM_PRESSURE);
        for (Domain d : Domain.values()) {
            assertThat(ScenarioId.defaults(d)).doesNotContain(ScenarioId.R1, ScenarioId.R2);
        }
        for (ScenarioId s : new ScenarioId[] {ScenarioId.R1, ScenarioId.R2}) {
            assertThat(AttemptAggregation.probeTimeoutSec(s)).isEqualTo(15);
            assertThat(AttemptAggregation.boundary(s, 13_500L, true)).isTrue();
        }
    }
}
