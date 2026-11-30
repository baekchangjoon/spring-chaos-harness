package com.chaos.config;

/** Redis 접속 env 키(부트 버전별 상이). */
public record RedisConfig(String hostEnv, String portEnv) {
}
