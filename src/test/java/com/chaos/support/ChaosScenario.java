package com.chaos.support;

import java.lang.annotation.*;
import org.junit.jupiter.api.Tag;

/**
 * 대상 서비스 카오스 시나리오(red 허용, non-gating). 의존성 종류와 무관하게 붙인다
 * (DB·Kafka·Redis·인스턴스). 게이트가 아니라 격차 리포트 산출용이다.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Tag("ChaosScenario")
public @interface ChaosScenario {
}
