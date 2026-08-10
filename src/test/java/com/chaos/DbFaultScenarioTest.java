package com.chaos;

import static com.chaos.support.HttpProbe.awaitBaseline;
import static com.chaos.support.HttpProbe.probe;

import com.chaos.scenario.DependencyScenarios;
import com.chaos.support.ChaosScenario;
import com.chaos.support.ChaosStack;
import com.chaos.support.ChaosTarget;
import com.chaos.support.Dependency;
import com.chaos.support.GapReport;
import com.chaos.support.HttpProbe;
import com.chaos.support.Targets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * DB 장애 시나리오(S1~S5) — 서비스당 스택 1회 기동 후 연속 실행.
 * S1/S2/S3/S5 는 공통 러너, S4(커넥션풀 고갈)는 DB 고유 시나리오다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DbFaultScenarioTest {

    static List<ChaosTarget> targets() {
        return Targets.ALL;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("targets")
    @ChaosScenario
    void scenarios(ChaosTarget t) {
        try (ChaosStack stack = ChaosStack.forTarget(t)) {
            stack.start();
            String base = stack.baseUri();
            String ep = t.dbEndpoint();

            HttpProbe.Result baseline = probe(base, ep, 10);
            // 정상상태 확립 실패는 배선 문제 → 격차 집계 제외(Assumption).
            Assumptions.assumeTrue(baseline.responded(), t.name() + " baseline 확립 실패");

            DependencyScenarios.runNetworkScenarios(stack, t, Dependency.DB, "DB", baseline);

            // S4: 커넥션풀 고갈 — DB 고유(Hikari 기본 10 + 여유로 동시 15). 무한 대기 금지
            stack.faults(Dependency.DB).latency(2000);
            HttpProbe.PoolResult s4 = HttpProbe.concurrent(base, ep, 15, 30);
            GapReport.add(new GapReport.Cell(t.name(), "DB", "S4 pool-exhaust",
                    s4.allResponded(), s4.allResponded() && s4.maxMs() < 15000,
                    "동시 15req, 응답 " + s4.responded() + "/15, 최대 " + s4.maxMs() + "ms"));
            stack.faults(Dependency.DB).clearToxics();
            awaitBaseline(base, ep, baseline.status(), 30);

            // S6: 서비스-레벨 락 경합 — 대상 테이블에 배타 락 보유 중 서비스 엔드포인트가
            // 무한 hang 없이 응답하는가(락/statement 타임아웃으로 5xx 빠른 실패가 이상 신호).
            if (t.lockTable() != null) {
                // 프로브 verdict 는 락 보유 중에 확정하고, 락 해제(close) 실패가 그 verdict 를
                // 덮어쓰지 않도록 분리한다.
                HttpProbe.Result s6 = null;
                AutoCloseable lock = null;
                try {
                    lock = stack.sqlFaults().holdTableLock(t.lockTable());
                    s6 = probe(base, ep, 15);
                } catch (Exception e) {
                    GapReport.add(new GapReport.Cell(t.name(), "DB", "S6 table-lock",
                            false, false, "락 주입 오류: " + e.getClass().getSimpleName()));
                } finally {
                    if (lock != null) {
                        try {
                            lock.close();
                        } catch (Exception ignored) {
                            // 락 해제 실패는 프로브 verdict 를 훼손하지 않는다(best-effort)
                        }
                    }
                }
                if (s6 != null) {
                    GapReport.add(new GapReport.Cell(t.name(), "DB", "S6 table-lock",
                            s6.responded(), s6.isHttpStatus() && s6.status() >= 500, s6.evidence(baseline)));
                }
                awaitBaseline(base, ep, baseline.status(), 30);
            } else {
                GapReport.add(new GapReport.Cell(t.name(), "DB", "S6 table-lock",
                        true, false, "N/A: health 엔드포인트(특정 테이블 미조회)"));
            }
        }
        GapReport.flush();
    }

    @AfterAll
    void writeReport() {
        GapReport.write(Path.of("docs/resilience-gap-report.md"));
    }
}
