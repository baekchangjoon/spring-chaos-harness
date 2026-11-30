package com.chaos.plan;

import com.chaos.config.Domain;
import com.chaos.config.Wiring;

/** 계획된 셀 1개. 키 규칙은 리포트 셀과 같다: injector|wiring|domain|service|scenarioId. */
public record PlannedCell(String injector, Wiring wiring, Domain domain, String service, ScenarioId scenario) {

    public String key() {
        return key(injector, wiring, domain, service, scenario);
    }

    public static String key(String injector, Wiring wiring, Domain domain, String service, ScenarioId scenario) {
        return injector + "|" + wiring.display() + "|" + domain + "|" + service + "|" + scenario.id();
    }
}
