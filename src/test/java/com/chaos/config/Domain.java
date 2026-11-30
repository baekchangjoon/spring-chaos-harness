package com.chaos.config;

/** 장애 도메인. DB/KAFKA/REDIS 는 주입기 SPI 경유, INSTANCE 는 docker-api(SPI 밖). */
public enum Domain {
    DB, KAFKA, REDIS, INSTANCE;

    public boolean viaSpi() {
        return this != INSTANCE;
    }
}
