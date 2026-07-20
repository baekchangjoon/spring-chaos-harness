package com.chaos.support;

/** 대상 서비스 ChaosTarget 레지스트리. */
public final class Targets {

    private Targets() {
    }

    public static final ChaosTarget DIARY = new ChaosTarget(
            "diary", DbKind.POSTGRES, "diary", "postgres", "postgrespw", 8082,
            "/actuator/health", "/actuator/health",
            /* needsKafka */ true,
            /* needsRedis */ false, null, null,
            /* needsDiaryStub */ false,
            "chaos-diary:local");
}
