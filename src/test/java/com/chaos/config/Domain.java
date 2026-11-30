package com.chaos.config;

/** 장애 도메인. DB/KAFKA/REDIS 는 주입기 SPI 경유, INSTANCE 는 docker-api(SPI 밖). */
public enum Domain {
    DB, KAFKA, REDIS, INSTANCE;

    public boolean viaSpi() {
        return this != INSTANCE;
    }

    /** SPI 도메인의 의존성. INSTANCE 는 의존성이 아니다. */
    public com.chaos.support.Dependency dependency() {
        return switch (this) {
            case DB -> com.chaos.support.Dependency.DB;
            case KAFKA -> com.chaos.support.Dependency.KAFKA;
            case REDIS -> com.chaos.support.Dependency.REDIS;
            case INSTANCE -> throw new IllegalStateException("INSTANCE 는 의존성이 아니다");
        };
    }
}
