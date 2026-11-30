package com.chaos.config;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** K1/K2 소비 체인 정의. payloadTemplate 에서만 ${chaos.uuid}·${chaos.now} 를 쓸 수 있다. */
public record KafkaChainConfig(String topic, String payloadTemplate, String resultPath, String jsonPath) {

    /** 렌더링마다 새 UUID(한 렌더링 안에서는 같은 값)와 현재 시각으로 치환한다. */
    public String renderPayload() {
        return Substitution.apply(payloadTemplate,
                Map.of("uuid", UUID.randomUUID().toString(), "now", Instant.now().toString()));
    }
}
