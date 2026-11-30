package com.chaos.support;

/** 장애를 주입할 수 있는 인프라 의존성. 프록시 포트·이름은 {@link StackWiring} 이 정한다(배선은 스택 소유). */
public enum Dependency {
    DB, KAFKA, REDIS
}
