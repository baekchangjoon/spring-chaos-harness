package com.chaos.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.plan.ScenarioId;
import com.chaos.support.Unit;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class AttemptAggregationTest {

    static Attempt http(Verdict v, String status, long ms) {
        return Attempt.http(v, v == Verdict.PASS, false, status, ms, false, "status=" + status);
    }

    @Test
    @DisplayName("REQ-079: 어느 시도든 RED 면 RED")
    void redWins() {
        assertThat(AttemptAggregation.aggregate(List.of(http(Verdict.PASS, "200", 1), http(Verdict.PASS, "200", 1),
                http(Verdict.RED, "TIMEOUT", 15000)))).isEqualTo(Verdict.RED);
    }

    @Test
    @DisplayName("REQ-079: RED 가 없으면 최빈값")
    void majority() {
        assertThat(AttemptAggregation.aggregate(List.of(http(Verdict.PASS, "200", 1),
                http(Verdict.INVALID, "-", 0), http(Verdict.PASS, "200", 1)))).isEqualTo(Verdict.PASS);
    }

    @Test
    @DisplayName("REQ-079: 동률이면 INVALID → NS → NA → PASS 순")
    void tieOrder() {
        assertThat(AttemptAggregation.aggregate(List.of(http(Verdict.PASS, "200", 1), http(Verdict.INVALID, "-", 0))))
                .isEqualTo(Verdict.INVALID);
        assertThat(AttemptAggregation.aggregate(List.of(http(Verdict.PASS, "200", 1), http(Verdict.NA, "-", 0))))
                .isEqualTo(Verdict.NA);
    }

    @Test
    @DisplayName("REQ-079: 대표 시도는 집계 verdict 와 같은 첫 시도")
    void representativeAttempt() {
        List<Attempt> a = List.of(http(Verdict.PASS, "200", 1), http(Verdict.RED, "TIMEOUT", 15000),
                http(Verdict.RED, "500", 30));
        assertThat(AttemptAggregation.representative(a)).isEqualTo(1);
    }

    @Test
    @DisplayName("REQ-080: 흔들림 — verdict·상태·responded·recovered 가 다르면 flaky")
    void flaky() {
        assertThat(AttemptAggregation.flaky(List.of(http(Verdict.PASS, "200", 1), http(Verdict.INVALID, "-", 0),
                http(Verdict.PASS, "200", 1)))).isTrue();
        assertThat(AttemptAggregation.flaky(List.of(http(Verdict.RED, "500", 1), http(Verdict.RED, "TIMEOUT", 15000),
                http(Verdict.RED, "500", 1)))).isTrue();
        assertThat(AttemptAggregation.flaky(List.of(Attempt.pool(Verdict.RED, false, false, 15, 15, 100, false, "e"),
                Attempt.pool(Verdict.RED, false, false, 12, 15, 30000, true, "e")))).isTrue();
        assertThat(AttemptAggregation.flaky(List.of(Attempt.recovery(Verdict.PASS, true, true, true, "e"),
                Attempt.recovery(Verdict.RED, false, false, false, "e")))).isTrue();
        assertThat(AttemptAggregation.flaky(List.of(http(Verdict.RED, "500", 1), http(Verdict.RED, "500", 2))))
                .isFalse();
    }

    @Test
    @DisplayName("REQ-080: 경계 — 응답 시간이 프로브 타임아웃의 90% 이상(무응답은 아님)")
    void boundaryThresholds() {
        assertThat(AttemptAggregation.boundary(ScenarioId.S2, 36000L, true)).isTrue();
        assertThat(AttemptAggregation.boundary(ScenarioId.S2, 35999L, true)).isFalse();
        assertThat(AttemptAggregation.boundary(ScenarioId.S4, 27000L, true)).isTrue();
        assertThat(AttemptAggregation.boundary(ScenarioId.S1, 13500L, true)).isTrue();
        assertThat(AttemptAggregation.boundary(ScenarioId.S1, 13499L, true)).isFalse();
        assertThat(AttemptAggregation.boundary(ScenarioId.S2, 40000L, false)).isFalse();
    }
}
