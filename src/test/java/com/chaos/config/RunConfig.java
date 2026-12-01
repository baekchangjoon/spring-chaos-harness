package com.chaos.config;

import com.chaos.plan.ScenarioId;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 실행 계획 항목. injectors 는 SPI 도메인이 있으면 필수, INSTANCE 만 있으면 null.
 * scenarios 가 null 이면 도메인 기본 집합. wiring 생략 의존성은 PROXIED.
 */
public record RunConfig(List<String> targets, List<String> injectors, Set<Domain> domains,
                        List<ScenarioId> scenarios, Map<Domain, Wiring> wiring, Map<ScenarioId, Integer> repeat) {

    /** repeat 없는 형식. */
    public RunConfig(List<String> targets, List<String> injectors, Set<Domain> domains, List<ScenarioId> scenarios,
                     Map<Domain, Wiring> wiring) {
        this(targets, injectors, domains, scenarios, wiring, Map.of());
    }

    /** 도메인의 배선. SERVICE 는 서비스 자신이라 배선 개념이 없다(NA, 3단계 설계 5.1). */
    public Wiring wiringFor(Domain d) {
        if (d == Domain.SERVICE) {
            return Wiring.NA;
        }
        return wiring.getOrDefault(d, Wiring.PROXIED);
    }
}
