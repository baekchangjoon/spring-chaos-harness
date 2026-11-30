package com.chaos.plan;

import com.chaos.config.Domain;
import com.chaos.config.TargetConfig;
import com.chaos.config.Wiring;
import java.util.List;

/**
 * 실행 단위 = 스택 1개. 키는 (대상, 주입기, 배선, 도메인)이다(계획 개정 1 I10).
 * INSTANCE 단위의 주입기는 {@code docker-api}, 배선은 NA 다.
 */
public record RunUnit(TargetConfig target, String injector, Wiring wiring, Domain domain, List<ScenarioId> scenarios) {

    @Override
    public String toString() {
        return key();
    }

    public String key() {
        return target.name() + "|" + injector + "|" + wiring.display() + "|" + domain;
    }
}
