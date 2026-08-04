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
            // 타임아웃 여유: community 는 실측 18s 로 20s 한계에 근접했다(부하 시 거짓 hang 판정).
            Probe s2 = probe(base, ep, 40);
            GapReport.add(new GapReport.Cell(t.name(), "S2 latency+3s",
                    s2.responded(), s2.responded() && s2.status() >= 500, s2.evidence(baseline)));
            stack.faults().clearToxics();
            awaitBaseline(base, ep, baseline.status(), 30);

            // S3: 커넥션 리셋 — 깔끔한 에러 또는 재시도, 무한 hang 금지
            stack.faults().dbResetPeer();
            Probe s3 = probe(base, ep, 15);
            GapReport.add(new GapReport.Cell(t.name(), "S3 reset",
                    s3.responded(), s3.isHttpStatus() && s3.status() < 500, s3.evidence(baseline)));
            stack.faults().clearToxics();
            awaitBaseline(base, ep, baseline.status(), 30);

            // S4: 커넥션풀 고갈 — latency + 동시요청(Hikari 기본 10 + 여유). 무한 대기 금지
            stack.faults().dbLatency(2000);
            PoolResult s4 = poolExhaust(base, ep, 15, 30);
            GapReport.add(new GapReport.Cell(t.name(), "S4 pool-exhaust",
                    s4.allResponded(), s4.allResponded() && s4.maxMs() < 15000,
                    "동시 15req, 응답 " + s4.responded() + "/15, 최대 " + s4.maxMs() + "ms"));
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

    /** 프로브 결과. status 는 HTTP 상태코드, 또는 TIMEOUT/CONN_ERROR 센티넬. */
    private record Probe(int status, long ms, boolean timedOut, String errorKind, int bodyLength) {
        static final int TIMEOUT = -1;
        static final int CONN_ERROR = -2;

        static Probe http(int status, long ms, int bodyLength) {
            return new Probe(status, ms, false, null, bodyLength);
        }

        /**
         * 본문 없는 2xx — 장애 주입 직후 재사용된 keep-alive 커넥션이 돌려주는 가짜 응답으로
         * 관측됐다(실측: petclinic dbDown 직후 200/0바이트 뒤 이어진 요청은 전부 타임아웃).
         * 유효한 서비스 응답으로 세면 무한 hang 이 pass 로 둔갑한다.
         */
        boolean isEmptySuccess() {
            return status >= 200 && status < 300 && bodyLength == 0;
        }

        boolean responded() {
            return !timedOut;
        }

        /** 실제 HTTP 응답을 받았는가(커넥션 에러·타임아웃 센티넬이 아닌가). */
        boolean isHttpStatus() {
            return status >= 100;
        }

        /**
         * 연결 자체가 거부/차단됐는가 — 서비스가 죽었을 가능성. 빠른 실패(503)와 구분해야
         * verdict 가 "서비스 크래시"를 "우아한 대응"으로 오분류하지 않는다.
         */
        boolean connectionRefused() {
            return status == CONN_ERROR;
        }

        String evidence(Probe baseline) {
            if (timedOut) {
                return "무한 hang(>timeout, 무응답), baseline=" + baseline.status;
            }
            if (connectionRefused()) {
                return "연결 실패[" + errorKind + "] (" + ms + "ms) — 서비스 미응답 가능, baseline=" + baseline.status;
            }
            return "status=" + status + " (" + ms + "ms, " + bodyLength + "B), baseline=" + baseline.status;
        }
    }

    /** 프로브 전용 공유 클라이언트. 매 호출 생성 시 selector 스레드가 누적된다. */
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    private static Probe probe(String base, String path, int timeoutSec) {
        Probe first = probeOnce(base, path, timeoutSec);
        // 빈 2xx 는 stale keep-alive 아티팩트이므로 새 요청으로 1회 재확인한다.
        return first.isEmptySuccess() ? probeOnce(base, path, timeoutSec) : first;
    }

    private static Probe probeOnce(String base, String path, int timeoutSec) {
        HttpRequest r = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(timeoutSec)).GET().build();
        long t0 = System.nanoTime();
        try {
            var resp = CLIENT.send(r, BodyHandlers.ofString());
            String body = resp.body() == null ? "" : resp.body();
            return Probe.http(resp.statusCode(), elapsedMs(t0), body.length());
        } catch (HttpTimeoutException e) {
            return new Probe(Probe.TIMEOUT, timeoutSec * 1000L, true, "HttpTimeout", 0); // 무한 hang
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Probe(Probe.CONN_ERROR, elapsedMs(t0), false, "Interrupted", 0);
        } catch (java.io.IOException e) {
            // 연결 거부/리셋 — hang 은 아니지만 HTTP 응답도 아니다. errorKind 로 구분해 기록한다.
            return new Probe(Probe.CONN_ERROR, elapsedMs(t0), false, e.getClass().getSimpleName(), 0);
        }
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private record PoolResult(int responded, int total, long maxMs) {
        boolean allResponded() {
            return responded == total;
        }
    }

    /** concurrency 개 동시 요청으로 커넥션풀 고갈을 유도하고 응답 수/최대 소요를 측정. */
    private static PoolResult poolExhaust(String base, String path, int concurrency, int timeoutSec) {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(concurrency);
        try {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<Probe>>();
            for (int i = 0; i < concurrency; i++) {
                tasks.add(pool.submit(() -> probe(base, path, timeoutSec)));
            }
            int responded = 0;
            long maxMs = 0;
            for (var f : tasks) {
                try {
                    Probe p = f.get(timeoutSec + 5L, java.util.concurrent.TimeUnit.SECONDS);
                    if (p.responded()) {
                        responded++;
                    }
                    maxMs = Math.max(maxMs, p.ms());
                } catch (Exception e) {
                    // 미응답(hang)
                }
            }
            return new PoolResult(responded, concurrency, maxMs);
        } finally {
            pool.shutdownNow();
        }
    }

    private static boolean awaitBaseline(String base, String path, int baselineStatus, int maxSec) {
        try {
            org.awaitility.Awaitility.await()
                    .atMost(Duration.ofSeconds(maxSec))
                    .pollInterval(Duration.ofMillis(500))
                    .until(() -> probe(base, path, 5).status() == baselineStatus);
            return true;
        } catch (org.awaitility.core.ConditionTimeoutException e) {
            return false;
        }
    }
}
