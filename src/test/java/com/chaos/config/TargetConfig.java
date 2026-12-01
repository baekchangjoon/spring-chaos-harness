package com.chaos.config;

import java.util.Map;

/** 대상 서비스 1개(구 ChaosTarget). */
public record TargetConfig(String name, String image, int port, String profile, String health, String baseline,
                           String stimulus, DbConfig db, Map<String, String> env, Dependencies dependencies,
                           KafkaChainConfig kafkaChain, SourceConfig source, Visibility visibility,
                           Map<String, VariantConfig> variants) {

    /** 변형 없는 형식. */
    public TargetConfig(String name, String image, int port, String profile, String health, String baseline,
                        String stimulus, DbConfig db, Map<String, String> env, Dependencies dependencies,
                        KafkaChainConfig kafkaChain, SourceConfig source, Visibility visibility) {
        this(name, image, port, profile, health, baseline, stimulus, db, env, dependencies, kafkaChain, source,
                visibility, Map.of());
    }

    public boolean hasDomain(Domain d) {
        return switch (d) {
            case DB, INSTANCE, SERVICE -> true; // 모든 대상에 서비스가 있다
            case KAFKA -> dependencies.kafka();
            case REDIS -> dependencies.redis() != null;
        };
    }

    @Override
    public String toString() {
        return name;
    }
}
