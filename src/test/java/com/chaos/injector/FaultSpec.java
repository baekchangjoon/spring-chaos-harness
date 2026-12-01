package com.chaos.injector;

import com.chaos.support.Dependency;
import java.util.Map;

/**
 * 주입할 장애 1건. params: ms(LATENCY/TIMEOUT), kbps(BANDWIDTH), workers(CPU_SATURATE),
 * bytes·pct·activeMb·cleanMb(MEM_PRESSURE). argv 변수 {@code ${chaos.fault.*}} 의 출처는 params 뿐이다.
 */
public record FaultSpec(FaultKind kind, Dependency dependency, Map<String, Long> params) {

    public static FaultSpec of(FaultKind kind, Dependency dep) {
        return new FaultSpec(kind, dep, Map.of());
    }

    public static FaultSpec down(Dependency dep) {
        return of(FaultKind.DOWN_REFUSE, dep);
    }

    public static FaultSpec blackhole(Dependency dep) {
        return of(FaultKind.DOWN_BLACKHOLE, dep);
    }

    public static FaultSpec latency(Dependency dep, long ms) {
        return new FaultSpec(FaultKind.LATENCY, dep, Map.of("ms", ms));
    }

    public static FaultSpec reset(Dependency dep) {
        return of(FaultKind.RESET, dep);
    }

    public static FaultSpec timeout(Dependency dep, long ms) {
        return new FaultSpec(FaultKind.TIMEOUT, dep, Map.of("ms", ms));
    }

    public static FaultSpec callError(Dependency dep) {
        return of(FaultKind.CALL_ERROR, dep);
    }

    public static FaultSpec bandwidth(Dependency dep, long kbps) {
        return new FaultSpec(FaultKind.BANDWIDTH, dep, Map.of("kbps", kbps));
    }

    /** 서비스 CPU 포화(R1). 워커 수는 도구 간 강도 정규화를 위해 시나리오가 고정한다(3단계 설계 5.2). */
    public static FaultSpec cpuSaturate(int workers) {
        return new FaultSpec(FaultKind.CPU_SATURATE, Dependency.SERVICE, Map.of("workers", (long) workers));
    }

    /**
     * 서비스 메모리 압박(R2). bytes = 추가 점유 바이트, pct = ChaosBlade 용 제한 대비 %, activeMb·cleanMb = 관측 임계값
     * (3단계 설계 5.3·5.4).
     */
    public static FaultSpec memPressure(long bytes, int pct, long activeMb, long cleanMb) {
        return new FaultSpec(FaultKind.MEM_PRESSURE, Dependency.SERVICE,
                Map.of("bytes", bytes, "pct", (long) pct, "activeMb", activeMb, "cleanMb", cleanMb));
    }

    public long param(String name) {
        Long v = params.get(name);
        if (v == null) {
            throw new IllegalArgumentException(kind + " 에 파라미터 " + name + " 가 필요하다");
        }
        return v;
    }
}
