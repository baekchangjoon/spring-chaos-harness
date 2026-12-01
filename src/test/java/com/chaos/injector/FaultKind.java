package com.chaos.injector;

/**
 * 주입기가 다루는 장애 종류. DOWN_REFUSE(연결 거부)와 DOWN_BLACKHOLE(연결은 되나 무응답)은
 * 서로 다른 장애 의미이므로 구분한다(설계 5.3).
 */
public enum FaultKind {
    DOWN_REFUSE, DOWN_BLACKHOLE, LATENCY, RESET, TIMEOUT, BANDWIDTH,
    /** 의존성 호출이 즉시 예외로 실패한다(연결은 정상). 앱 내부 도구만 만들 수 있다(2단계 설계 6.2). */
    CALL_ERROR,
    /** 서비스 컨테이너 CPU 포화. params workers(워커당 부하 100% 고정). SERVICE 대상 전용(3단계 설계 5.1). */
    CPU_SATURATE,
    /** 서비스 컨테이너 메모리 압박. params bytes·pct·activeMb·cleanMb. SERVICE 대상 전용(3단계 설계 5.1). */
    MEM_PRESSURE
}
