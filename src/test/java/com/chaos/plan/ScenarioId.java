package com.chaos.plan;

import com.chaos.config.Domain;
import com.chaos.injector.FaultKind;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 시나리오 카탈로그(설계 5.4). 셀 키에는 {@link #id()} 를 쓰고, 표시 라벨은 기준선 표기를 유지한다.
 */
public enum ScenarioId {
    // 2단계: 주입 없이 판정 요청 1회(변형 이미지 교란 측정, 설계 6.2). 기본 시나리오에 없다.
    S0("S0", "S0 no-fault", Set.of(Domain.DB), null),
    S1("S1", "S1 down", Set.of(Domain.DB, Domain.KAFKA, Domain.REDIS), FaultKind.DOWN_REFUSE),
    // 이름 규칙 예외: 이 이름이 셀 키(scenarioId)와 gap-cells.json 직렬화 값이라 바꾸면 기준선과 키가 깨진다
    S1b("S1b", "S1b down-blackhole", Set.of(Domain.DB, Domain.KAFKA, Domain.REDIS), FaultKind.DOWN_BLACKHOLE), // NOSONAR java:S115
    S2("S2", "S2 latency+3s", Set.of(Domain.DB, Domain.KAFKA, Domain.REDIS), FaultKind.LATENCY),
    S3("S3", "S3 reset", Set.of(Domain.DB, Domain.KAFKA, Domain.REDIS), FaultKind.RESET),
    S4("S4", "S4 pool-exhaust", Set.of(Domain.DB), FaultKind.LATENCY),
    S5("S5", "S5 recover", Set.of(Domain.DB, Domain.KAFKA, Domain.REDIS), FaultKind.DOWN_REFUSE),
    S6("S6", "S6 table-lock", Set.of(Domain.DB), null),
    // 2단계: 의존성 호출 예외(앱 내부 도구만, 설계 6.2). 기본 시나리오에 없다.
    S7("S7", "S7 call-error", Set.of(Domain.DB), FaultKind.CALL_ERROR),
    K1("K1", "K1 consume-chain", Set.of(Domain.KAFKA), null), // 주입 없이 소비 체인만 확인
    K2("K2", "K2 catch-up-after-outage", Set.of(Domain.KAFKA), FaultKind.DOWN_REFUSE),
    I1("I1", "I1 freeze", Set.of(Domain.INSTANCE), null),
    I2("I2", "I2 kill+restart", Set.of(Domain.INSTANCE), null),
    I3("I3", "I3 cpu-throttle 5%", Set.of(Domain.INSTANCE), null),
    I4("I4", "I4 memory-pressure 96MB", Set.of(Domain.INSTANCE), null),
    // 3단계: 판정 경계에 걸리지 않는 짧은 지연(설계 5.2). 기본 시나리오에 없다.
    S8("S8", "S8 latency+300ms", Set.of(Domain.DB), FaultKind.LATENCY),
    // 3단계: 서비스 컨테이너 자원 장애(설계 5.2·5.3). SERVICE 도메인, 기본 시나리오에 없다.
    R1("R1", "R1 cpu-saturate", Set.of(Domain.SERVICE), FaultKind.CPU_SATURATE),
    R2("R2", "R2 mem-pressure", Set.of(Domain.SERVICE), FaultKind.MEM_PRESSURE);

    private final String id;
    private final String label;
    private final Set<Domain> domains;
    private final FaultKind requiredFault;

    ScenarioId(String id, String label, Set<Domain> domains, FaultKind requiredFault) {
        this.id = id;
        this.label = label;
        this.domains = domains;
        this.requiredFault = requiredFault;
    }

    public String id() {
        return id;
    }

    public String label() {
        return label;
    }

    public Set<Domain> domains() {
        return domains;
    }

    /** SPI 주입기에 요구하는 장애 종류. S6·I* 는 SPI 밖, K1 은 주입이 없어 비어 있다. */
    public Optional<FaultKind> requiredFault() {
        return Optional.ofNullable(requiredFault);
    }

    /** 주입기 SPI 를 경유하는가(S6·I* 는 아님). */
    public boolean viaSpi() {
        return requiredFault != null;
    }

    public static ScenarioId fromId(String id) {
        for (ScenarioId s : values()) {
            if (s.id.equals(id)) {
                return s;
            }
        }
        throw new IllegalArgumentException("알 수 없는 시나리오 ID: " + id);
    }

    /** 기준선 라벨("I3 cpu-throttle 5%")의 첫 토큰으로 찾는다. */
    public static ScenarioId fromLabel(String label) {
        return fromId(label.trim().split("\\s+")[0]);
    }

    /** 도메인별 기본 시나리오 집합(S1b 제외). K1/K2 는 kafkaChain 대상만 — 필터는 RunPlanner. */
    public static List<ScenarioId> defaults(Domain d) {
        return switch (d) {
            case DB -> List.of(S1, S2, S3, S5, S4, S6);
            case KAFKA -> List.of(S1, S2, S3, S5, K1, K2);
            case REDIS -> List.of(S1, S2, S3, S5);
            case INSTANCE -> List.of(I1, I2, I3, I4);
            case SERVICE -> List.of(); // 자원 시나리오는 명시할 때만 돈다(3단계 설계 5.2)
        };
    }
}
