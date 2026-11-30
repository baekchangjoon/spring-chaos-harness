package com.chaos;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.config.Domain;
import com.chaos.plan.RunUnit;
import com.chaos.scenario.ScenarioClassSupport;
import com.chaos.support.ChaosScenario;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Kafka 링크 장애 시나리오(S1·S2·S3·S5) — 브로커 장애가 동기 요청 경로로 새는지. 실행 단위는 설정의 runs 에서 RunPlanner 가 정한다(대상 × 주입기 × 배선).
 * red 는 발견이지 실패가 아니다(chaosReport 는 non-gating). 대상이 0건이면 오류 없이 넘어간다(REQ-060).
 */
class KafkaFaultScenarioTest {

    static List<RunUnit> units() {
        return ScenarioClassSupport.units(Domain.KAFKA);
    }

    @ParameterizedTest(name = "{0}", allowZeroInvocations = true)
    @MethodSource("units")
    @ChaosScenario
    void scenarios(RunUnit unit) {
        // red 는 발견이지 실패가 아니다 — 단언하는 것은 계획된 시나리오가 모두 셀로 기록됐다는 사실이다
        assertThat(ScenarioClassSupport.runSpi(unit)).isEqualTo(unit.scenarios().size());
    }

    @AfterAll
    static void finish() {
        ScenarioClassSupport.finish();
    }
}
