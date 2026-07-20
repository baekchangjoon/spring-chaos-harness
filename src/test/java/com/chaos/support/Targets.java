package com.chaos.support;

import java.util.List;

/** 대상 서비스 ChaosTarget 레지스트리. */
public final class Targets {

    private Targets() {
    }

    // baselineReadPath 는 우선 /actuator/health(DB 헬스 지표 경유로 DB 접근을 실검증) 사용.
    // 시나리오 단계에서 서비스별 실 read/seed 계약으로 확장.

    public static final ChaosTarget DIARY = new ChaosTarget(
            "diary", DbKind.POSTGRES, "diary", "docker", 8082,
            "/actuator/health", "/actuator/health",
            true, false, null, null, false, "chaos-diary:local");

    public static final ChaosTarget ANALYTICS = new ChaosTarget(
            "analytics", DbKind.POSTGRES, "analytics", "docker", 8086,
            "/actuator/health", "/actuator/health",
            true, false, null, null, false, "chaos-analytics:local");

    public static final ChaosTarget MINDGRAPH = new ChaosTarget(
            "mindgraph", DbKind.POSTGRES, "mindgraph", "docker", 8083,
            "/actuator/health", "/actuator/health",
            true, true, "SPRING_REDIS_HOST", "SPRING_REDIS_PORT", true, "chaos-mindgraph:local");

    public static final ChaosTarget AUTH_USER = new ChaosTarget(
            "auth-user", DbKind.MYSQL, "authuser", "docker", 8081,
            "/actuator/health", "/actuator/health",
            false, true, "SPRING_DATA_REDIS_HOST", "SPRING_DATA_REDIS_PORT", false, "chaos-authuser:local");

    public static final ChaosTarget COMMUNITY = new ChaosTarget(
            "community", DbKind.MYSQL, "community", "docker", 8085,
            "/actuator/health", "/actuator/health",
            true, false, null, null, false, "chaos-community:local");

    /** 관계형 DB 대상 전체(petclinic 제외 — buildpacks 이미지 별도). */
    public static final List<ChaosTarget> ALL = List.of(
            DIARY, ANALYTICS, MINDGRAPH, AUTH_USER, COMMUNITY);
}
