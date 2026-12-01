package com.chaos.support;

/**
 * 장애 대상(인프라 의존성 또는 서비스 자신). DB/KAFKA/REDIS 의 프록시 포트·이름은 {@link StackWiring} 이 정한다
 * (배선은 스택 소유). SERVICE 는 서비스 컨테이너 자신으로, 프록시·배선 대상이 아니다(3단계 설계 5.1, D-31).
 */
public enum Dependency {
    DB, KAFKA, REDIS, SERVICE
}
