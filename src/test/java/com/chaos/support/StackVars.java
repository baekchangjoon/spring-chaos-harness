package com.chaos.support;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/** command 주입기 argv 변수 계산(설계 6.3). 컨테이너 없이 계산할 수 있게 ChaosStack 에서 분리했다. */
public final class StackVars {

    private static final AtomicInteger SEQ = new AtomicInteger();

    private StackVars() {
    }

    public static Map<String, String> compute(String depContainerId, String depHost, int depPort,
                                              String serviceContainerId, Integer servicePort, String runId,
                                              String stackId) {
        Map<String, String> v = new HashMap<>();
        v.put("dep.container", depContainerId);
        v.put("dep.host", depHost);
        v.put("dep.port", String.valueOf(depPort));
        if (serviceContainerId != null) {
            v.put("service.container", serviceContainerId);
            v.put("service.port", String.valueOf(servicePort));
        }
        v.put("run.id", runId);
        v.put("stack.id", stackId);
        return v;
    }

    /** {@code ${chaos.db.kind}} 값(스택 범위, 3단계 설계 5.7): mysql | postgres. */
    public static String dbKind(DbKind kind) {
        return kind.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** SERVICE 대상 변수: 의존성 변수(dep.*) 없이 서비스·실행·스택 변수만(REQ-108). */
    public static Map<String, String> computeService(String serviceContainerId, Integer servicePort, String runId,
                                                     String stackId) {
        Map<String, String> v = new HashMap<>();
        if (serviceContainerId != null) {
            v.put("service.container", serviceContainerId);
            v.put("service.port", String.valueOf(servicePort));
        }
        v.put("run.id", runId);
        v.put("stack.id", stackId);
        return v;
    }

    /** 실행 ID 끝 4자 + JVM 내 순번 3자리 + 무작위 4 hex. 같은 실행 안에서 스택마다 다르다. */
    public static String newStackId(String runId) {
        String tail = runId.length() >= 4 ? runId.substring(runId.length() - 4) : runId;
        return String.format("%s-%03d-%04x", tail, SEQ.incrementAndGet() % 1000,
                ThreadLocalRandom.current().nextInt(0x10000));
    }
}
