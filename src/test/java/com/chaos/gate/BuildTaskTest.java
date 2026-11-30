package com.chaos.gate;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.support.ChaosScenario;
import com.chaos.support.HarnessSelfTestTag;
import com.chaos.support.Precondition;
import com.chaos.support.Unit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * REQ-010: 게이트(SelfTest+Precondition+Unit)와 리포트(ChaosScenario)의 태그 분리 계약.
 * 기본 {@code test} 태스크는 build.gradle 에서 HarnessSelfTest/Precondition 태그만 실행하고
 * ChaosScenario 는 별도 non-gating {@code chaosReport} 태스크로 실행한다(관측으로 확인).
 * 이 테스트는 마커 애노테이션이 올바른 태그를 갖는지(분리 메커니즘)를 검증한다.
 */
@HarnessSelfTestTag
class BuildTaskTest {

    @Test
    @DisplayName("REQ-010: ChaosScenario/HarnessSelfTest/Precondition/Unit 태그 계약")
    void tagContract() {
        assertThat(ChaosScenario.class.getAnnotation(Tag.class).value()).isEqualTo("ChaosScenario");
        assertThat(HarnessSelfTestTag.class.getAnnotation(Tag.class).value()).isEqualTo("HarnessSelfTest");
        assertThat(Precondition.class.getAnnotation(Tag.class).value()).isEqualTo("Precondition");
        assertThat(Unit.class.getAnnotation(Tag.class).value()).isEqualTo("Unit");
    }
}
