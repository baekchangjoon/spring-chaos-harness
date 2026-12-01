package com.chaos.scenario;

import com.chaos.support.HttpProbe;

/**
 * 시나리오 판정식(설계 5.4). 2026-08 기준선 코드의 조건을 그대로 옮긴 순수 함수이며 주입기를 입력으로
 * 받지 않는다 — 같은 관측이면 어느 주입기든 같은 판정이다(REQ-028).
 */
public final class ScenarioJudge {

    public record Judgement(boolean minMet, boolean idealMet, String evidence) {
    }

    private ScenarioJudge() {
    }

    /** S1/S1b down — 유한 시간 응답, 이상 = 503 명시적 degrade. */
    public static Judgement s1(HttpProbe.Result r, HttpProbe.Result baseline) {
        return new Judgement(r.responded(), r.status() == 503, r.evidence(baseline));
    }

    /** S2 지연 — 상한 시간 내 종료, 이상 = 5xx 빠른 실패. */
    public static Judgement s2(HttpProbe.Result r, HttpProbe.Result baseline) {
        return new Judgement(r.responded(), r.responded() && r.status() >= 500, r.evidence(baseline));
    }

    /** S3 리셋 — 무한 hang 금지, 이상 = 깔끔한 응답(<500). */
    public static Judgement s3(HttpProbe.Result r, HttpProbe.Result baseline) {
        return new Judgement(r.responded(), r.isHttpStatus() && r.status() < 500, r.evidence(baseline));
    }

    /** S4 풀 고갈 — 전부 응답, 이상 = 최대 15초 미만. */
    public static Judgement s4(HttpProbe.PoolResult pr) {
        return new Judgement(pr.allResponded(), pr.allResponded() && pr.maxMs() < 15000,
                "동시 " + pr.total() + "req, 응답 " + pr.responded() + "/" + pr.total() + ", 최대 " + pr.maxMs() + "ms");
    }

    /** S5 복구 — 30초 내 baseline 복귀. */
    public static Judgement s5(boolean recovered, int baselineStatus) {
        return new Judgement(recovered, recovered,
                recovered ? "복구 후 status=" + baselineStatus + " 복귀" : "30s 내 복구 실패");
    }

    /** S7 호출 예외 — S1 과 같은 기준(의존성 실패 시 빨리, 명시적으로 실패). */
    public static Judgement s7(HttpProbe.Result r, HttpProbe.Result baseline) {
        return s1(r, baseline);
    }

    /** S0 무장애 — 유한 시간 응답이면 최소, 5xx 가 아니면 이상. 증거는 상태·응답 시간. */
    public static Judgement s0(HttpProbe.Result r) {
        return new Judgement(r.responded(), r.isHttpStatus() && r.status() < 500, r.evidence(r));
    }

    /** S8 짧은 지연(300ms) — 유한 시간 응답이면 최소, 응답 & HTTP 상태 < 500 이면 이상(3단계 설계 5.2). */
    public static Judgement s8(HttpProbe.Result r, HttpProbe.Result baseline) {
        return new Judgement(r.responded(), r.isHttpStatus() && r.status() < 500, r.evidence(baseline));
    }

    /** R1 CPU 포화 — 유한 시간 응답이면 최소, 응답 & 1,000ms 미만이면 이상(3단계 설계 5.2). */
    public static Judgement r1(HttpProbe.Result r, HttpProbe.Result baseline) {
        return new Judgement(r.responded(), r.responded() && r.ms() < 1000, r.evidence(baseline));
    }

    /** R2 메모리 압박 — 응답 & 시도 중 사망 없음이면 최소, 응답 & 1,000ms 미만이면 이상(3단계 설계 5.2). */
    public static Judgement r2(HttpProbe.Result r, HttpProbe.Result baseline, boolean died) {
        return new Judgement(r.responded() && !died, r.responded() && !died && r.ms() < 1000, r.evidence(baseline));
    }

    /** S6 테이블 락 — 무한 hang 금지, 이상 = 5xx 빠른 실패(락/쿼리 타임아웃). */
    public static Judgement s6(HttpProbe.Result r, HttpProbe.Result baseline) {
        return new Judgement(r.responded(), r.isHttpStatus() && r.status() >= 500, r.evidence(baseline));
    }
}
