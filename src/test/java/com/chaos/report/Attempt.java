package com.chaos.report;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 반복 측정의 시도 1회(2단계 설계 6.6). 시나리오 유형별로 채우는 필드가 다르다:
 * HTTP 단건(S0·S1·S1b·S2·S3·S7)은 status·elapsedMs, S4 는 responded·total·maxMs, S5 는 recovered.
 * status 는 HTTP 코드 문자열 또는 TIMEOUT / CONN_ERROR, 판정하지 않은 시도(INVALID)는 "-".
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Attempt(Verdict verdict, boolean minMet, boolean idealMet, String status, Long elapsedMs,
                      Integer responded, Integer total, Long maxMs, Boolean recovered, boolean boundary,
                      String evidence) {

    public static Attempt http(Verdict v, boolean min, boolean ideal, String status, long elapsedMs, boolean boundary,
                               String evidence) {
        return new Attempt(v, min, ideal, status, elapsedMs, null, null, null, null, boundary, evidence);
    }

    public static Attempt pool(Verdict v, boolean min, boolean ideal, int responded, int total, long maxMs,
                               boolean boundary, String evidence) {
        return new Attempt(v, min, ideal, null, null, responded, total, maxMs, null, boundary, evidence);
    }

    public static Attempt recovery(Verdict v, boolean min, boolean ideal, boolean recovered, String evidence) {
        return new Attempt(v, min, ideal, null, null, null, null, null, recovered, false, evidence);
    }

    /** 판정 전에 끝난 시도(주입 실패 등). */
    public static Attempt invalid(String evidence) {
        return new Attempt(Verdict.INVALID, false, false, "-", null, null, null, null, null, false, evidence);
    }
}
