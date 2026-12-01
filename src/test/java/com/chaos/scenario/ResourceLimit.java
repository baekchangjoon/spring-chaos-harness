package com.chaos.scenario;

import com.chaos.plan.ScenarioId;

/**
 * 자원 시나리오가 시도마다 거는 서비스 컨테이너 제한(3단계 설계 5.3 2단계). 원복은 CPU 쿼터 −1, 메모리 2GiB 완화값이다.
 */
public enum ResourceLimit {
    /** {@code --cpus 1}(throttleCpu(100)). R1. */
    CPU_1CORE,
    /** {@code --memory 1024m}. R2. */
    MEM_1024;

    public static ResourceLimit of(ScenarioId s) {
        return switch (s) {
            case R1 -> CPU_1CORE;
            case R2 -> MEM_1024;
            default -> throw new IllegalArgumentException("자원 시나리오가 아님: " + s);
        };
    }
}
