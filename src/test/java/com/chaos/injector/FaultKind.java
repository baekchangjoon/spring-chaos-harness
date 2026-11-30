package com.chaos.injector;

/**
 * 주입기가 다루는 장애 종류. DOWN_REFUSE(연결 거부)와 DOWN_BLACKHOLE(연결은 되나 무응답)은
 * 서로 다른 장애 의미이므로 구분한다(설계 5.3).
 */
public enum FaultKind {
    DOWN_REFUSE, DOWN_BLACKHOLE, LATENCY, RESET, TIMEOUT, BANDWIDTH
}
