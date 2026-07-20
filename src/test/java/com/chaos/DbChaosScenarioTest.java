package com.chaos;

import com.chaos.support.ChaosStack;
import com.chaos.support.ChaosTarget;
import com.chaos.support.DbChaos;
import com.chaos.support.GapReport;
import com.chaos.support.Targets;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * DB 장애 시나리오(REQ-006 S1/S2/S5) — 서비스당 스택 1회 기동 후 연속 실행.
 * 각 시나리오의 verdict 를 {@link GapReport} 에 기록한다. red = 격차(발견), 실패 아님.
 * 무한 hang 은 HTTP 타임아웃으로 red 처리한다.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DbChaosScenarioTest {

    static List<ChaosTarget> targets() {
        return Targets.ALL;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("targets")
    @DbChaos
    void scenarios(ChaosTarget t) {
        try (ChaosStack stack = ChaosStack.forTarget(t)) {
            stack.start();
            String base = stack.baseUri();
            String ep = t.dbEndpoint();

            Probe baseline = probe(base, ep, 10);
            // 정상상태 확립 실패는 배선 문제 → 격차 집계 제외(Assumption).
            Assumptions.assumeTrue(baseline.responded(), t.name() + " baseline 확립 실패");

            // S1: DB down — 유한 시간 내 응답(무한 hang 금지), 이상=503
            stack.faults().dbDown();
            Probe s1 = probe(base, ep, 15);
            GapReport.add(new GapReport.Cell(t.name(), "S1 db-down",
                    s1.responded(), s1.status() == 503, s1.evidence(baseline)));
            stack.faults().dbRecover();
            awaitBaseline(base, ep, baseline.status(), 30);

            // S2: latency +3s — 상한 시간 내 종료(빠른 실패), 이상=타임아웃 처리
            stack.faults().dbLatency(3000);
            Probe s2 = probe(base, ep, 20);
            GapReport.add(new GapReport.Cell(t.name(), "S2 latency+3s",
                    s2.responded(), s2.responded() && s2.status() >= 500, s2.evidence(baseline)));
            stack.faults().clearToxics();
            awaitBaseline(base, ep, baseline.status(), 30);

            // S5: 일시 장애 후 복구 — 복구 후 정상 복귀
            stack.faults().dbDown();
            probe(base, ep, 10); // degraded
            stack.faults().dbRecover();
            boolean recovered = awaitBaseline(base, ep, baseline.status(), 30);
            GapReport.add(new GapReport.Cell(t.name(), "S5 recover",
                    recovered, recovered, recovered
                            ? "복구 후 status=" + baseline.status() + " 복귀"
                            : "30s 내 복구 실패"));
        }
    }

    @AfterAll
    void writeReport() {
        GapReport.write(Path.of("docs/resilience-gap-report.md"));
    }

    // --- probe helper ---

    private record Probe(int status, long ms, boolean timedOut) {
        boolean responded() {
            return !timedOut;
        }

        String evidence(Probe baseline) {
            return timedOut
                    ? "무한 hang(>timeout, 무응답), baseline=" + baseline.status
                    : "status=" + status + " (" + ms + "ms), baseline=" + baseline.status;
        }
    }

    private static Probe probe(String base, String path, int timeoutSec) {
        HttpClient c = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        HttpRequest r = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(timeoutSec)).GET().build();
        long t0 = System.nanoTime();
        try {
            var resp = c.send(r, BodyHandlers.discarding());
            return new Probe(resp.statusCode(), (System.nanoTime() - t0) / 1_000_000, false);
        } catch (HttpTimeoutException e) {
            return new Probe(-1, timeoutSec * 1000L, true); // 무한 hang
        } catch (Exception e) {
            // 커넥션 에러(리셋 등)는 hang 이 아니라 "빠른 실패" — 응답한 것으로 간주
            return new Probe(-2, (System.nanoTime() - t0) / 1_000_000, false);
        }
    }

    private static boolean awaitBaseline(String base, String path, int baselineStatus, int maxSec) {
        long deadline = System.nanoTime() + maxSec * 1_000_000_000L;
        while (System.nanoTime() < deadline) {
            if (probe(base, path, 5).status() == baselineStatus) {
                return true;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }
}
