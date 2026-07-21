package com.chaos.support;

import java.util.List;

/** 대상 서비스 ChaosTarget 레지스트리. */
public final class Targets {

    private Targets() {
    }

    // baselineReadPath = /actuator/health (DB 헬스 지표 경유로 DB 접근 실검증).
    // dbEndpoint = 시나리오 자극용 DB-touching GET. business GET 이 seed/auth 를 요구하는
    // 서비스(diary/mindgraph/auth-user)는 /actuator/health 로 대체(DataSourceHealthIndicator).

    public static final ChaosTarget DIARY = new ChaosTarget(
            "diary", DbKind.POSTGRES, "diary", "docker", 8082,
            "/actuator/health", "/actuator/health",
            true, false, null, null, false, "chaos-diary:local", "/actuator/health");

    public static final ChaosTarget ANALYTICS = new ChaosTarget(
            "analytics", DbKind.POSTGRES, "analytics", "docker", 8086,
            "/actuator/health", "/actuator/health",
            true, false, null, null, false, "chaos-analytics:local", "/internal/analytics/global");

    public static final ChaosTarget MINDGRAPH = new ChaosTarget(
            "mindgraph", DbKind.POSTGRES, "mindgraph", "docker", 8083,
            "/actuator/health", "/actuator/health",
            true, true, "SPRING_REDIS_HOST", "SPRING_REDIS_PORT", true, "chaos-mindgraph:local", "/actuator/health");

    public static final ChaosTarget AUTH_USER = new ChaosTarget(
            "auth-user", DbKind.MYSQL, "authuser", "docker", 8081,
            "/actuator/health", "/actuator/health",
            false, true, "SPRING_DATA_REDIS_HOST", "SPRING_DATA_REDIS_PORT", false, "chaos-authuser:local", "/actuator/health");

    public static final ChaosTarget COMMUNITY = new ChaosTarget(
            "community", DbKind.MYSQL, "community", "docker", 8085,
            "/actuator/health", "/actuator/health",
            true, false, null, null, false, "chaos-community:local", "/internal/posts");

    // petclinic: buildpacks 이미지, mysql 프로파일. /vets.html 이 DB(vet 목록)를 조회한다.
    public static final ChaosTarget PETCLINIC = new ChaosTarget(
            "petclinic", DbKind.MYSQL, "petclinic", "mysql", 8080,
            "/actuator/health", "/vets.html",
            false, false, null, null, false, "chaos-petclinic:local", "/vets.html");

    /** 관계형 DB 대상 전체(6 서비스). */
    public static final List<ChaosTarget> ALL = List.of(
            DIARY, ANALYTICS, MINDGRAPH, AUTH_USER, COMMUNITY, PETCLINIC);
}
