package com.chaos.report;

import com.chaos.plan.ScenarioId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 반복 시도 집계(REQ-079·080). */
public final class AttemptAggregation {

    /** 동률일 때 앞선 것을 고른다 — 결함 신호를 숨기지 않는 쪽. */
    private static final List<Verdict> TIE_ORDER = List.of(Verdict.RED, Verdict.INVALID, Verdict.NS, Verdict.NA,
            Verdict.PASS);

    private AttemptAggregation() {
    }

    /** 어느 시도든 RED 면 RED, 아니면 최빈값(동률이면 INVALID → NS → NA → PASS). */
    public static Verdict aggregate(List<Attempt> attempts) {
        if (attempts.stream().anyMatch(a -> a.verdict() == Verdict.RED)) {
            return Verdict.RED;
        }
        Map<Verdict, Integer> n = new EnumMap<>(Verdict.class);
        attempts.forEach(a -> n.merge(a.verdict(), 1, Integer::sum));
        int max = n.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        return TIE_ORDER.stream().filter(v -> n.getOrDefault(v, 0) == max).findFirst().orElseThrow();
    }

    /** 집계 verdict 와 같은 첫 시도의 인덱스(셀의 minMet·idealMet·evidence 출처). */
    public static int representative(List<Attempt> attempts) {
        Verdict v = aggregate(attempts);
        for (int i = 0; i < attempts.size(); i++) {
            if (attempts.get(i).verdict() == v) {
                return i;
            }
        }
        return 0;
    }

    /** verdict·상태·responded·recovered 중 하나라도 시도마다 다르면 흔들린 셀. */
    public static boolean flaky(List<Attempt> attempts) {
        return distinct(attempts, Attempt::verdict) || distinct(attempts, Attempt::status)
                || distinct(attempts, Attempt::responded) || distinct(attempts, Attempt::recovered);
    }

    private static boolean distinct(List<Attempt> attempts, java.util.function.Function<Attempt, Object> f) {
        return attempts.stream().map(f).filter(Objects::nonNull).distinct().count() > 1;
    }

    /** 판정 프로브 타임아웃(초). 1단계 값 그대로(설계 D-15). */
    public static int probeTimeoutSec(ScenarioId s) {
        return probeTimeoutSec(s, com.chaos.config.HarnessConfig.Defaults.DEFAULT_PROBE_TIMEOUT);
    }

    /** 판정 프로브 타임아웃(초). S2·S4 는 고정, 나머지(S8·R1·R2 포함)는 설정 defaults.probeTimeoutSeconds. */
    public static int probeTimeoutSec(ScenarioId s, int configuredSec) {
        return switch (s) {
            case S2 -> 40;
            case S4 -> 30;
            default -> configuredSec;
        };
    }

    /** 응답한 시도의 소요가 판정 프로브 타임아웃(기본값)의 90% 이상이면 경계. */
    public static boolean boundary(ScenarioId s, Long elapsedMs, boolean responded) {
        return boundary(s, elapsedMs, responded, com.chaos.config.HarnessConfig.Defaults.DEFAULT_PROBE_TIMEOUT);
    }

    /** 응답한 시도의 소요가 판정 프로브 타임아웃(설정값 반영)의 90% 이상이면 경계. */
    public static boolean boundary(ScenarioId s, Long elapsedMs, boolean responded, int configuredSec) {
        return responded && elapsedMs != null && elapsedMs >= probeTimeoutSec(s, configuredSec) * 900L;
    }
}
