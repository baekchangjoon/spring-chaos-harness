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
 * 서비스 자원 장애 시나리오(R1 CPU 포화, R2 메모리 압박, 3단계 설계 5.10). SERVICE 단위를 소비한다 — 이 클래스가 없으면
 * 계획된 R1·R2 셀이 만들어지지 않아 verifyReport ①이 실패한다(REQ-143). 단위는 DB direct 전용 스택을 쓰고 끝나면 버린다.
 * red 는 발견이지 실패가 아니다(chaosReport 는 non-gating). 대상이 0건이면 오류 없이 넘어간다.
 */
class ServiceResourceScenarioTest {

    static List<RunUnit> units() {
        return ScenarioClassSupport.units(Domain.SERVICE);
    }

    @ParameterizedTest(name = "{0}", allowZeroInvocations = true)
    @MethodSource("units")
    @ChaosScenario
    void scenarios(RunUnit unit) {
        assertThat(ScenarioClassSupport.runSpi(unit)).isEqualTo(unit.scenarios().size());
    }

    @AfterAll
    static void finish() {
        ScenarioClassSupport.finish();
    }
}
