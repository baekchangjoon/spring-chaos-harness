package com.chaos.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.Unit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class LoadParseTest {

    @Test
    @DisplayName("REQ-123: docker stats 의 '--'·빈 값은 관측 없음(empty)이고 오류로 끝나지 않는다")
    void dashesAndBlankAreEmpty() {
        assertThat(Load.parse("--", "-- / --")).isEmpty();
        assertThat(Load.parse("", "")).isEmpty();
        assertThat(Load.parse("98.5%", "--")).isEmpty();
        assertThat(Load.parse(null, "700MiB / 1GiB")).isEmpty();
    }

    @Test
    @DisplayName("REQ-119: MemUsage 앞부분을 MiB 로 파싱한다(700MiB / 1GiB → 700, 1.2GiB / 2GiB → 1229)")
    void memUsageToMib() {
        assertThat(Load.parse("1.0%", "700MiB / 1GiB")).hasValueSatisfying(l -> assertThat(l.memMb()).isEqualTo(700));
        assertThat(Load.parse("1.0%", "1.2GiB / 2GiB")).hasValueSatisfying(l -> assertThat(l.memMb()).isEqualTo(1229));
        assertThat(Load.parse("1.0%", "512KiB / 1GiB")).hasValueSatisfying(l -> assertThat(l.memMb()).isEqualTo(1));
    }

    @Test
    @DisplayName("REQ-123: CPUPerc '98.5%' → 98.5")
    void cpuPercent() {
        assertThat(Load.parse("98.5%", "700MiB / 1GiB")).hasValueSatisfying(l -> assertThat(l.cpuPct()).isEqualTo(98.5));
        assertThat(Load.parse("0.00%", "700MiB / 1GiB")).hasValueSatisfying(l -> assertThat(l.cpuPct()).isZero());
    }

    @Test
    @DisplayName("REQ-123: StackScenarioEnv 의 docker stats 한 줄 해석 — CLI 실패·'--'·여러 줄은 empty")
    void stackStatsLine() {
        assertThat(StackScenarioEnv.parseStats(true, "98.5%|700MiB / 1GiB"))
                .hasValueSatisfying(l -> assertThat(l.memMb()).isEqualTo(700));
        assertThat(StackScenarioEnv.parseStats(true, "--|-- / --")).isEmpty();
        assertThat(StackScenarioEnv.parseStats(false, "98.5%|700MiB / 1GiB")).isEmpty();
        assertThat(StackScenarioEnv.parseStats(true, "Error response from daemon: No such container: x")).isEmpty();
        assertThat(StackScenarioEnv.parseStats(true, "1%|1MiB / 1GiB\n2%|2MiB / 1GiB")).isEmpty();
    }
}
