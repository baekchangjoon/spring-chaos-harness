package com.chaos.injector;

import com.chaos.support.Dependency;
import java.util.Map;

/** 주입할 장애 1건. params: ms(LATENCY/TIMEOUT), kbps(BANDWIDTH). */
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

    public long param(String name) {
        Long v = params.get(name);
        if (v == null) {
            throw new IllegalArgumentException(kind + " 에 파라미터 " + name + " 가 필요하다");
        }
        return v;
    }
}
