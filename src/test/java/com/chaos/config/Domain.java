package com.chaos.config;

/**
 * 장애 도메인. DB/KAFKA/REDIS/SERVICE 는 주입기 SPI 경유, INSTANCE 는 docker-api(SPI 밖).
 * SERVICE 는 서비스 컨테이너 자신이 대상인 자원 장애(R1·R2)이고 설정에서 명시할 때만 돈다(3단계 설계 5.1).
 */
public enum Domain {
    DB, KAFKA, REDIS, INSTANCE, SERVICE;

    public boolean viaSpi() {
        return this != INSTANCE;
    }

    /** SPI 도메인의 장애 대상. INSTANCE 는 대상이 아니다. */
    public com.chaos.support.Dependency dependency() {
        return switch (this) {
            case DB -> com.chaos.support.Dependency.DB;
            case KAFKA -> com.chaos.support.Dependency.KAFKA;
            case REDIS -> com.chaos.support.Dependency.REDIS;
            case SERVICE -> com.chaos.support.Dependency.SERVICE;
            case INSTANCE -> throw new IllegalStateException("INSTANCE 는 의존성이 아니다");
        };
    }
}
