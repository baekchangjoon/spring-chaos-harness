package com.chaos.config;

/** 보조 의존성. redis 가 null 이면 Redis 를 쓰지 않는다. */
public record Dependencies(boolean kafka, RedisConfig redis) {
    public static final Dependencies NONE = new Dependencies(false, null);
}
