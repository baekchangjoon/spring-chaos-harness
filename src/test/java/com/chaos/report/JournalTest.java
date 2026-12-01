package com.chaos.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.chaos.injector.FaultKind;
import com.chaos.injector.InjectionPoint;
import com.chaos.injector.Verification;
import com.chaos.support.Unit;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@Unit
class JournalTest {

    static Journal.JournalEntry e(FaultKind k, long inj, long rec, String err, String source) {
        return new Journal.JournalEntry("r", "sha", "toxiproxy", "petclinic", "S1", k, inj, rec,
                Verification.ACTIVE, Verification.INACTIVE, err, source);
    }

    @Test
    @DisplayName("REQ-042: 요약은 FaultKind 별 건수·p50/p95·실패 건수·대표 사유를 집계한다")
    void summaryAggregates() {
        List<Journal.JournalEntry> es = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            es.add(e(FaultKind.LATENCY, i * 10, i, i <= 2 ? "boom" : null, "report"));
        }
        String md = JournalSummary.render("toxiproxy",
                new InjectorMeta(InjectionPoint.NETWORK_PROXY, List.of(), List.of(), List.of()), es, "r");
        assertThat(md).contains("| LATENCY | 10 | 50 | 100 | 5 | 10 | 2 | 0 | 0 |")
                .contains("주입 지점: `NETWORK_PROXY`").contains("대표 사유: boom (2건)");
    }

    @Test
    @DisplayName("REQ-042: self-test 저널 행은 요약에서 빠진다")
    void selftestEntriesExcludedFromSummary() {
        String md = JournalSummary.render("toxiproxy", null,
                List.of(e(FaultKind.RESET, 1, 1, null, "selftest")), "r");
        assertThat(md).doesNotContain("| RESET |");
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("REQ-081: 저널 요약은 source=report 행만 집계한다(prepare·cleanup 제외)")
    void summaryCountsReportRowsOnly() {
        var rep = e(com.chaos.injector.FaultKind.LATENCY, 5, 5, null, "report");
        var prep = new Journal.JournalEntry("r", "sha", "toxiproxy", "petclinic", null, null, 6000, 0, null, null, null,
                "prepare", "DB", null, null, "independent", "stk");
        String md = JournalSummary.render("toxiproxy",
                new InjectorMeta(com.chaos.injector.InjectionPoint.NETWORK_PROXY, java.util.List.of(), java.util.List.of(),
                        java.util.List.of()), java.util.List.of(rep, prep), "r");
        String withoutPrep = JournalSummary.render("toxiproxy",
                new InjectorMeta(com.chaos.injector.InjectionPoint.NETWORK_PROXY, java.util.List.of(), java.util.List.of(),
                        java.util.List.of()), java.util.List.of(rep), "r");
        org.assertj.core.api.Assertions.assertThat(md).isEqualTo(withoutPrep);
    }

    @Test
    @DisplayName("REQ-042: 요약은 INVALID 로 끝난 주입(verifyActive 없음·INACTIVE) 건수를 따로 센다")
    void summaryCountsInvalidRows() {
        var judged = e(FaultKind.LATENCY, 1, 1, null, "report");
        var injectFailed = new Journal.JournalEntry("r", "sha", "toxiproxy", "petclinic", "S2", FaultKind.LATENCY, 1, 0,
                null, null, "inject boom", "report");
        var inactive = new Journal.JournalEntry("r", "sha", "toxiproxy", "petclinic", "S2", FaultKind.LATENCY, 1, 0,
                Verification.INACTIVE, Verification.INACTIVE, "verifyActive=INACTIVE", "report");
        var restoreFailed = new Journal.JournalEntry("r", "sha", "toxiproxy", "petclinic", "S2", FaultKind.LATENCY, 1, 1,
                Verification.ACTIVE, Verification.ACTIVE, "restore failed", "report");
        String md = JournalSummary.render("toxiproxy", null, List.of(judged, injectFailed, inactive, restoreFailed), "r");
        assertThat(md).contains("| 실패 | INVALID | 원복 미확인 |")
                .contains("| LATENCY | 4 | 1 | 1 | 0 | 1 | 3 | 2 | 0 |")
                .contains("INVALID 합계: 2");
    }
}
