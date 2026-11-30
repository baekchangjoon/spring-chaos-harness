package com.chaos.report;

import com.chaos.config.Domain;
import com.chaos.config.Wiring;
import com.chaos.plan.ScenarioId;

/** 리포트 테스트용 셀 생성기. */
final class ReportFixtures {

    private ReportFixtures() {
    }

    static Cell cell(String service, ScenarioId s, Verdict v, String runId) {
        return cell("toxiproxy", Wiring.PROXIED, Domain.DB, service, s, v, runId, "status=200 (5ms, 2B), baseline=200");
    }

    static Cell cell(String injector, Wiring w, Domain d, String service, ScenarioId s, Verdict v, String runId,
                     String evidence) {
        boolean min = v == Verdict.PASS;
        return new Cell(runId, injector, w, d, service, s, s.label(), v, min, false, evidence,
                "img", "rev", "sha", "2026-11-30T00:00:00Z");
    }
}
