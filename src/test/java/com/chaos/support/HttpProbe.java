package com.chaos.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 서비스 HTTP 엔드포인트를 관측하는 프로브. 시나리오는 이 결과로 "대응 행동"을 판정한다.
 * 무한 hang 은 타임아웃으로, 연결 거부는 별도 종류로 구분해 기록한다.
 */
public final class HttpProbe {

    /** 프로브 전용 공유 클라이언트(매 호출 생성 시 selector 스레드가 누적된다). */
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    private HttpProbe() {
    }

    /** 프로브 결과. status 는 HTTP 상태코드, 또는 TIMEOUT/CONN_ERROR 센티넬. */
    public record Result(int status, long ms, boolean timedOut, String errorKind, int bodyLength) {

        public static final int TIMEOUT = -1;
        public static final int CONN_ERROR = -2;

        static Result http(int status, long ms, int bodyLength) {
            return new Result(status, ms, false, null, bodyLength);
        }

        /**
         * 본문 없는 2xx — 장애 주입 직후 재사용된 keep-alive 커넥션이 돌려주는 가짜 응답으로
         * 관측됐다(실측: petclinic 장애 직후 200/0바이트 뒤 이어진 요청은 전부 타임아웃).
         * 유효한 서비스 응답으로 세면 무한 hang 이 pass 로 둔갑한다.
         */
        boolean isEmptySuccess() {
            return status >= 200 && status < 300 && bodyLength == 0;
        }

        /** 유한 시간 내 응답했는가(= 무한 hang 이 아닌가). */
        public boolean responded() {
            return !timedOut;
        }

        /** 실제 HTTP 응답을 받았는가(센티넬이 아닌가). */
        public boolean isHttpStatus() {
            return status >= 100;
        }

        /** 연결 자체가 거부/차단됐는가 — 서비스가 죽었을 가능성(빠른 실패와 구분). */
        public boolean connectionRefused() {
            return status == CONN_ERROR;
        }

        public String evidence(Result baseline) {
            if (timedOut) {
                return "무한 hang(>timeout, 무응답), baseline=" + baseline.status;
            }
            if (connectionRefused()) {
                return "연결 실패[" + errorKind + "] (" + ms + "ms) — 서비스 미응답 가능, baseline=" + baseline.status;
            }
            return "status=" + status + " (" + ms + "ms, " + bodyLength + "B), baseline=" + baseline.status;
        }
    }

    public static Result probe(String base, String path, int timeoutSec) {
        Result first = probeOnce(base, path, timeoutSec);
        // 빈 2xx 는 stale keep-alive 아티팩트이므로 새 요청으로 1회 재확인한다.
        return first.isEmptySuccess() ? probeOnce(base, path, timeoutSec) : first;
    }

    private static Result probeOnce(String base, String path, int timeoutSec) {
        HttpRequest r = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(Duration.ofSeconds(timeoutSec)).GET().build();
        long t0 = System.nanoTime();
        try {
            var resp = CLIENT.send(r, BodyHandlers.ofString());
            String body = resp.body() == null ? "" : resp.body();
            return Result.http(resp.statusCode(), elapsedMs(t0), body.length());
        } catch (HttpTimeoutException e) {
            return new Result(Result.TIMEOUT, timeoutSec * 1000L, true, "HttpTimeout", 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(Result.CONN_ERROR, elapsedMs(t0), false, "Interrupted", 0);
        } catch (java.io.IOException e) {
            return new Result(Result.CONN_ERROR, elapsedMs(t0), false, e.getClass().getSimpleName(), 0);
        }
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** 동시 요청 결과(커넥션풀 고갈 관측용). */
    public record PoolResult(int responded, int total, long maxMs) {
        public boolean allResponded() {
            return responded == total;
        }
    }

    /** concurrency 개 동시 요청을 보내 응답 수/최대 소요를 측정한다. */
    public static PoolResult concurrent(String base, String path, int concurrency, int timeoutSec) {
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        try {
            var tasks = new ArrayList<Future<Result>>();
            for (int i = 0; i < concurrency; i++) {
                tasks.add(pool.submit(() -> probe(base, path, timeoutSec)));
            }
            int responded = 0;
            long maxMs = 0;
            for (Future<Result> f : tasks) {
                try {
                    Result p = f.get(timeoutSec + 5L, TimeUnit.SECONDS);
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

    /** baseline 상태코드로 복귀할 때까지 대기. 복귀하면 true. */
    public static boolean awaitBaseline(String base, String path, int baselineStatus, int maxSec) {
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
