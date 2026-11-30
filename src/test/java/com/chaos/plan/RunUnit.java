package com.chaos.plan;

import com.chaos.config.Domain;
import com.chaos.config.TargetConfig;
import com.chaos.config.Wiring;
import java.util.List;
import java.util.Map;

/**
 * 실행 단위 = 스택 1개. 키는 (대상, 주입기, 배선, 도메인)이다(계획 개정 1 I10).
 * INSTANCE 단위의 주입기는 {@code docker-api}, 배선은 NA 다.
 */
public record RunUnit(TargetConfig target, String injector, Wiring wiring, Domain domain, List<ScenarioId> scenarios,
                      Map<ScenarioId, Integer> repeat) {

    /** 반복 없는 형식. */
    public RunUnit(TargetConfig target, String injector, Wiring wiring, Domain domain, List<ScenarioId> scenarios) {
        this(target, injector, wiring, domain, scenarios, Map.of());
    }

    /** 시나리오 반복 수(설정 없으면 1). */
    public int repeatOf(ScenarioId s) {
        return repeat.getOrDefault(s, 1);
    }

    @Override
    public String toString() {
        return key();
    }

    public String key() {
        return target.name() + "|" + injector + "|" + wiring.display() + "|" + domain;
    }
}
