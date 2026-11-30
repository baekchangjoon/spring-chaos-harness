package com.chaos.report;

import com.chaos.config.Domain;
import com.chaos.config.Wiring;
import com.chaos.plan.PlannedCell;
import com.chaos.plan.ScenarioId;
import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * 판정 결과 1개 + 출처 메타. 키는 {@code injector|wiring|domain|service|scenarioId}.
 * verdict 는 명시 저장한다(minMet 에서 파생하지 않는다, REQ-037).
 */
public record Cell(String runId, String injector, Wiring wiring, Domain domain, String service, ScenarioId scenario,
                   String label, Verdict verdict, boolean minMet, boolean idealMet, String evidence,
                   String imageId, String sourceRev, String harnessSha, String timestamp,
                   @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                   java.util.List<Attempt> attempts,
                   @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                   Boolean flaky) {

    /** 반복 정보 없는 형식(gap 저장소·1단계). */
    public Cell(String runId, String injector, Wiring wiring, Domain domain, String service, ScenarioId scenario,
                String label, Verdict verdict, boolean minMet, boolean idealMet, String evidence,
                String imageId, String sourceRev, String harnessSha, String timestamp) {
        this(runId, injector, wiring, domain, service, scenario, label, verdict, minMet, idealMet, evidence, imageId,
                sourceRev, harnessSha, timestamp, null, null);
    }

    public String key() {
        return PlannedCell.key(injector, wiring, domain, service, scenario);
    }

    @JsonIgnore
    public boolean isBaseline() {
        return runId != null && runId.startsWith("baseline-");
    }
}
